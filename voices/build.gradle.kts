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
    // ONNX Runtime's Java API: the app brings the Android build of it (onnxruntime-android), the tests the desktop one
    compileOnly(libs.onnxruntime)
    api(libs.okhttp)
    api(libs.coroutines.core)
    implementation(libs.serialization.json)
    testImplementation(libs.onnxruntime)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.coroutines.test)
}

// Booklark's own ONNX Runtime for the tests, when BOOKLARK_ORT names it
apply(from = rootProject.file("gradle/onnxruntime-tests.gradle.kts"))

tasks.test {
    // ONNX Runtime sends Microsoft telemetry unless told not to
    environment("ORT_DISABLE_TELEMETRY", "1")
    useJUnit()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // the model is too big to download in every build: the tests that speak run when it is here (see SupertonicTest)
    // the same for a Piper voice (see PiperTest). Inputs, so the tests run again when a model is given or taken away
    for (name in listOf("BOOKLARK_SUPERTONIC", "BOOKLARK_PIPER")) {
        val dir = System.getenv(name).orEmpty()
        inputs.property(name, dir)
        if (dir.isNotEmpty()) environment(name, dir)
    }
    // where the speech tests leave WAV files to be listened to, when asked
    System.getenv("BOOKLARK_SPEECH_OUT")?.let { environment("BOOKLARK_SPEECH_OUT", it) }
}

// The model for the speech tests, fetched and checked by the app's own downloader:
// gradle :voices:fetchSupertonic -Pinto=dir
tasks.register<JavaExec>("fetchSupertonic") {
    group = "verification"
    description = "Fetches Supertonic 3 for the speech tests"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.brainiac.booklark.voices.FetchModelKt")
    args(providers.gradleProperty("into").getOrElse(layout.buildDirectory.dir("supertonic-3").get().asFile.path))
}

// A Piper voice for the speech tests, the same way: gradle :voices:fetchPiper -Pinto=dir [-Pvoice=key]
tasks.register<JavaExec>("fetchPiper") {
    group = "verification"
    description = "Fetches a Piper voice for the speech tests"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.brainiac.booklark.voices.FetchModelKt")
    args(
        providers.gradleProperty("into").getOrElse(layout.buildDirectory.dir("piper").get().asFile.path),
        providers.gradleProperty("voice").getOrElse("it_IT-paola-medium"),
    )
}

// The Piper voices the app offers, from their model cards (see PiperCatalogTool):
// gradle :voices:piperCatalog [-Prevision=sha], which rewrites src/main/resources/piper-voices.json
tasks.register<JavaExec>("piperCatalog") {
    group = "build setup"
    description = "Lists the Piper voices whose licence allows selling, pinned to one revision"
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.brainiac.booklark.voices.PiperCatalogToolKt")
    args(
        providers.gradleProperty("into").getOrElse(file("src/main/resources/piper-voices.json").path),
        providers.gradleProperty("revision").getOrElse(""),
    )
}
