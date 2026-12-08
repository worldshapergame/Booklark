import org.gradle.process.ExecOperations
import java.util.Properties
import javax.inject.Inject

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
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
    implementation(libs.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.okhttp)
    testImplementation(libs.okhttp.mockwebserver)
}

/**
 * The translation library (`native/src/main/cpp/translate`, Bergamot from the submodules) built for this machine with
 * the SDK's CMake, so the tests can translate with the same code the phone runs. Its build folder is kept, so only what
 * changed is compiled again.
 */
abstract class HostLibrary : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val source: DirectoryProperty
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
        exec.exec { commandLine(cmake.get(), "--build", build.path, "--target", "booklark_translate") }
        val name = System.mapLibraryName("booklark_translate")
        File(build, name).copyTo(library.get().asFile, overwrite = true)
    }
}

val sdk: File? = (System.getenv("ANDROID_HOME") ?: System.getenv("ANDROID_SDK_ROOT")
    ?: rootProject.file("local.properties").takeIf { it.isFile }
        ?.let { f -> Properties().apply { f.inputStream().use(::load) }.getProperty("sdk.dir") })?.let(::File)

val hostLibrary = tasks.register<HostLibrary>("hostLibrary") {
    group = "verification"
    description = "Builds the translation library for this machine, for the tests"
    val root = rootProject.layout.projectDirectory
    source.set(root.dir("native/src/main/cpp/translate"))
    sources.from(root.dir("native/src/main/cpp/translate"))
    sources.from(fileTree(root.dir("native/third_party/translations/inference")) {
        include("src/translator/**", "3rd_party/ssplit-cpp/src/**", "marian-fork/CMakeLists.txt", "marian-fork/cmake/**",
            "marian-fork/src/**")
        // written by the build itself; documentation and code that isn't built
        exclude("**/git_revision.h", "**/.git", "marian-fork/src/3rd_party/fbgemm/**", "marian-fork/src/3rd_party/onnxjs/**",
            "**/test/**", "**/tests/**", "**/docs/**")
    })
    sources.from(fileTree(root.dir("native/third_party/pcre2")) { include("CMakeLists.txt", "cmake/**", "src/**"); exclude("**/.git") })
    val tools = File(sdk ?: File("/nonexistent"), "cmake/4.1.2/bin")
    cmake.set(File(tools, "cmake").takeIf { it.canExecute() }?.path ?: "cmake")
    ninja.set(File(tools, "ninja").takeIf { it.canExecute() }?.path ?: "ninja")
    work.set(layout.buildDirectory.dir("host/build"))
    library.set(layout.buildDirectory.file("host/" + System.mapLibraryName("booklark_translate")))
}

tasks.test {
    useJUnit()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // The models are too big to download in every build: the tests that translate for real run when a folder of them
    // is given (see BergamotTest), with this machine's build of the library (or the one in BOOKLARK_TRANSLATE_LIB).
    // Inputs, so the tests run again when they are given or taken away.
    val models = System.getenv("BOOKLARK_TRANSLATE").orEmpty()
    inputs.property("BOOKLARK_TRANSLATE", models)
    // where a book translated for real is left to look at, when wanted
    System.getenv("BOOKLARK_TRANSLATE_OUT")?.let { environment("BOOKLARK_TRANSLATE_OUT", it) }
    if (models.isNotEmpty()) {
        environment("BOOKLARK_TRANSLATE", models)
        val given = System.getenv("BOOKLARK_TRANSLATE_LIB")
        if (given.isNullOrEmpty()) {
            inputs.files(hostLibrary)
            environment("BOOKLARK_TRANSLATE_LIB", hostLibrary.get().library.get().asFile.path)
        } else {
            inputs.file(given)
            environment("BOOKLARK_TRANSLATE_LIB", given)
        }
    }
}

// The app's list of translation models, from Mozilla's registry (see TranslationCatalogTool):
// gradle :translate:translationCatalog, which rewrites src/main/resources/translation-models.json
tasks.register<JavaExec>("translationCatalog") {
    group = "build setup"
    description = "Lists Mozilla's released translation models, each file pinned by size and SHA-256"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.brainiac.booklark.translate.TranslationCatalogToolKt")
    args(providers.gradleProperty("into").getOrElse(file("src/main/resources/translation-models.json").path))
}

// Models for the tests, fetched and checked by the app's own downloader, each into a folder named by its pack id:
// gradle :translate:fetchModels -Pinto=dir [-Ppairs=en-it,it-en,en-de]
tasks.register<JavaExec>("fetchModels") {
    group = "verification"
    description = "Fetches translation models for the tests"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.brainiac.booklark.translate.FetchModelsKt")
    args(
        providers.gradleProperty("into").getOrElse(layout.buildDirectory.dir("models").get().asFile.path),
        providers.gradleProperty("pairs").getOrElse("en-it,it-en,en-de"),
    )
}
