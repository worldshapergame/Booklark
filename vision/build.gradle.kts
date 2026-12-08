import org.gradle.process.ExecOperations
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    // the model packs and their downloader
    api(project(":voices"))
    // ONNX Runtime's Java API: the app brings the Android build of it (onnxruntime-android), the tests the desktop one
    compileOnly(libs.onnxruntime)
    testImplementation(libs.onnxruntime)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

/**
 * The picture enhancer (`native/src/main/cpp/upscale`, ncnn from its submodule) built for this machine with the SDK's
 * CMake, so the tests can enhance pictures with the same code the phone runs. Its build folder is kept, so only what
 * changed is compiled again.
 */
abstract class HostLibrary : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val source: DirectoryProperty
    @get:Input abstract val target: Property<String>
    @get:Input abstract val cmake: Property<String>
    @get:Input abstract val ninja: Property<String>
    @get:Internal abstract val work: DirectoryProperty
    @get:OutputFile abstract val library: RegularFileProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction fun run() {
        val build = work.get().asFile.apply { mkdirs() }
        exec.exec {
            commandLine(cmake.get(), "-S", source.get().asFile.path, "-B", build.path, "-G", "Ninja",
                "-DCMAKE_MAKE_PROGRAM=${ninja.get()}", "-DCMAKE_BUILD_TYPE=Release")
            // the JNI headers of the JDK running the build
            environment("JAVA_HOME", System.getProperty("java.home"))
        }
        exec.exec { commandLine(cmake.get(), "--build", build.path, "--target", target.get()) }
        File(build, System.mapLibraryName(target.get())).copyTo(library.get().asFile, overwrite = true)
    }
}

val sdk: File? = (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    ?: rootProject.file("local.properties").takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) }.getProperty("sdk.dir") })?.let(::File)

val hostLibrary = tasks.register<HostLibrary>("hostLibrary") {
    group = "verification"
    description = "Builds the picture enhancer for this machine, for the tests"
    val root = rootProject.layout.projectDirectory
    source.set(root.dir("native/src/main/cpp/upscale"))
    target.set("booklark_upscale")
    sources.from(root.dir("native/src/main/cpp/upscale"))
    sources.from(fileTree(root.dir("native/third_party/ncnn")) {
        include("CMakeLists.txt", "cmake/**", "src/**", "glslang/**")
        // glslang's tests and CI, and git's own files
        exclude("glslang/Test/**", "glslang/gtests/**", "glslang/kokoro/**", "**/.git")
    })
    val tools = File(sdk ?: File("/nonexistent"), "cmake/4.1.2/bin")
    cmake.set(File(tools, "cmake").takeIf { it.canExecute() }?.path ?: "cmake")
    ninja.set(File(tools, "ninja").takeIf { it.canExecute() }?.path ?: "ninja")
    work.set(layout.buildDirectory.dir("host/build"))
    library.set(layout.buildDirectory.file("host/" + System.mapLibraryName("booklark_upscale")))
}

// Booklark's own ONNX Runtime for the tests, when BOOKLARK_ORT names it
apply(from = rootProject.file("gradle/onnxruntime-tests.gradle.kts"))

tasks.test {
    // ONNX Runtime sends Microsoft telemetry unless told not to
    environment("ORT_DISABLE_TELEMETRY", "1")
    useJUnit()
    // pages drawn with the machine's fonts, without a screen
    systemProperty("java.awt.headless", "true")
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // the models are too big to download in every build: the tests that read run when they are here (see OcrTest).
    // An input, so the tests run again when they are given or taken away
    val dir = System.getenv("BOOKLARK_OCR").orEmpty()
    inputs.property("BOOKLARK_OCR", dir)
    if (dir.isNotEmpty()) environment("BOOKLARK_OCR", dir)
    // where the tests leave pictures of what they found, when asked
    System.getenv("BOOKLARK_OCR_OUT")?.let { environment("BOOKLARK_OCR_OUT", it) }
    // The enhancer takes a while to build for this machine the first time (ncnn, and glslang for its GPU shaders), so
    // the tests that enhance for real run when BOOKLARK_UPSCALE is set (see UpscalerTest), with this machine's build of
    // the library (or the one in BOOKLARK_UPSCALE_LIB) and the app's models, made by :native:upscaleModels.
    val upscale = System.getenv("BOOKLARK_UPSCALE").orEmpty()
    inputs.property("BOOKLARK_UPSCALE", upscale)
    System.getenv("BOOKLARK_UPSCALE_OUT")?.let { environment("BOOKLARK_UPSCALE_OUT", it) }
    if (upscale.isNotEmpty()) {
        val models = rootProject.layout.projectDirectory.dir("native/build/upscale")
        dependsOn(":native:upscaleModels")
        inputs.dir(models.dir("assets"))
        inputs.dir(models.dir("fp32"))
        environment("BOOKLARK_UPSCALE", models.dir("assets/upscale").asFile.path)
        environment("BOOKLARK_UPSCALE_FP32", models.dir("fp32").asFile.path)
        val given = System.getenv("BOOKLARK_UPSCALE_LIB")
        if (given.isNullOrEmpty()) {
            inputs.files(hostLibrary)
            environment("BOOKLARK_UPSCALE_LIB", hostLibrary.get().library.get().asFile.path)
        } else {
            inputs.file(given)
            environment("BOOKLARK_UPSCALE_LIB", given)
        }
    }
}

// The models for the tests, fetched and checked by the app's own downloader, each into a folder named by its id:
// gradle :vision:fetchOcr -Pinto=dir [-Ppacks=ocr-eslav,ocr-flatten]
tasks.register<JavaExec>("fetchOcr") {
    group = "verification"
    description = "Fetches the text recognition models for the tests"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.brainiac.booklark.vision.FetchOcrKt")
    args(
        providers.gradleProperty("into").getOrElse(layout.buildDirectory.dir("ocr").get().asFile.path),
        providers.gradleProperty("packs").getOrElse(""),
    )
}
