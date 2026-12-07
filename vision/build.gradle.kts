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
