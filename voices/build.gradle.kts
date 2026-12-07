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

tasks.test {
    // ONNX Runtime sends Microsoft telemetry unless told not to
    environment("ORT_DISABLE_TELEMETRY", "1")
    useJUnit()
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    // the model is too big to download in every build: the tests that speak run when it is here (see SupertonicTest)
    System.getenv("BOOKLARK_SUPERTONIC")?.let { environment("BOOKLARK_SUPERTONIC", it) }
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
