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
    implementation(libs.serialization.json)
    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
}

tasks.test {
    useJUnit()
    // fixtures generated from real PDFs live next to the tests
    systemProperty("fixtures", rootProject.file("core/src/test/fixtures").absolutePath)
    // -PartDir=... writes the procedural textures as PNGs (see ArtDump)
    systemProperty("artDir", (findProperty("artDir") as String?) ?: "")
    testLogging.showStandardStreams = findProperty("artDir") != null
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
