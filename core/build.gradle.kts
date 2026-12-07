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
    // BOOKLARK_FFPROBE=/usr/bin/ffprobe: the audiobook files are checked by ffprobe and decoded by ffmpeg too
    val probe = System.getenv("BOOKLARK_FFPROBE").orEmpty()
    inputs.property("BOOKLARK_FFPROBE", probe)
    if (probe.isNotEmpty()) environment("BOOKLARK_FFPROBE", probe)
    // BOOKLARK_PDFTOTEXT=/usr/bin/pdftotext: scanned PDFs are read back by poppler (pdftotext, pdfinfo, pdffonts)
    val pdftotext = System.getenv("BOOKLARK_PDFTOTEXT").orEmpty()
    inputs.property("BOOKLARK_PDFTOTEXT", pdftotext)
    if (pdftotext.isNotEmpty()) environment("BOOKLARK_PDFTOTEXT", pdftotext)
    System.getenv("BOOKLARK_PDF_OUT")?.takeIf { it.isNotEmpty() }?.let { environment("BOOKLARK_PDF_OUT", it); outputs.upToDateWhen { false } }
    System.getenv("BOOKLARK_AUDIOBOOK_OUT")?.takeIf { it.isNotEmpty() }?.let { environment("BOOKLARK_AUDIOBOOK_OUT", it); outputs.upToDateWhen { false } }
    testLogging { events("failed"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
