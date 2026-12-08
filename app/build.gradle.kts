import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.jar.JarFile
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.roborazzi)
    alias(libs.plugins.licensee)
}

// Release signing (the APK and the Play bundle): the upload key from the environment (CI secrets) if there is one, else
// the debug key, which CI keeps in a cache so every build installs over the last one. Google Play signs what it hands
// out with the app's own key; the upload key only shows Play who sent the bundle.
val keystorePath: String? = System.getenv("BOOKLARK_UPLOAD_KEYSTORE")?.takeIf { it.isNotEmpty() && file(it).exists() }

composeCompiler {
    // Booklark's release build keeps its names (proguard-rules.pro), so Compose needs no mapping file to read crashes
    includeComposeMappingFile = false
}

android {
    namespace = "com.brainiac.booklark"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    // the NDK :native builds with, also used here to strip debug symbols from the native libraries in the APK
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "com.brainiac.booklark"
        minSdk = 26
        // Android 16: what Play asks of new apps and updates since August 2026 (CI's emulator runs it too)
        targetSdk = 36
        versionCode = (findProperty("booklarkVersionCode") as String?)?.toInt() ?: 1
        versionName = (findProperty("booklarkVersionName") as String?) ?: "0.1-dev"
        // phones are arm64; x86_64 is for the emulator in CI
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    signingConfigs {
        if (keystorePath != null) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("BOOKLARK_UPLOAD_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("BOOKLARK_UPLOAD_KEY_ALIAS")
                keyPassword = System.getenv("BOOKLARK_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // R8: the libraries cut down to what Booklark uses (Compose's icons alone are most of the code otherwise)
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = if (keystorePath != null) signingConfigs.getByName("release") else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    testOptions {
        unitTests { isIncludeAndroidResources = true }
    }

    // CI runs the emulator tests on the release build too (-PbooklarkTestBuildType=release), as R8 left it
    testBuildType = providers.gradleProperty("booklarkTestBuildType").getOrElse("debug")
    // lint's release checks run where the APK is built; the emulator job leaves them out (-PbooklarkLintVital=false),
    // as they change nothing in the APK and fetch lint's own tool from Maven Central, which refuses busy CI machines
    lint { checkReleaseBuilds = providers.gradleProperty("booklarkLintVital").map { it.toBoolean() }.getOrElse(true) }

    // the emulator tests check espeak-ng on the phone against what piper-tts made of the same texts
    sourceSets["androidTest"].assets.srcDir(rootProject.file("voices/src/test/resources"))

    packaging {
        resources { excludes += listOf("META-INF/{AL2.0,LGPL2.1}", "META-INF/LICENSE*", "META-INF/NOTICE*") }
        // Booklark's own ONNX Runtime and its JNI library (onnxRuntime<Variant>Libs, below) are packaged ahead of the
        // Maven library's
        jniLibs { pickFirsts += listOf("**/libonnxruntime.so", "**/libonnxruntime4j_jni.so") }
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

// Every library in the app must be under a licence that allows selling it alongside AGPL code (MuPDF's): the build
// fails otherwise, so a proprietary library (as ML Kit was) can't slip in again. Native code from the git submodules
// is checked the same way by scripts/check-native-licenses.py. The list is shown in the About screen.
licensee {
    for (id in listOf("Apache-2.0", "MIT", "BSD-2-Clause", "BSD-3-Clause", "0BSD", "ISC", "Zlib", "MPL-2.0", "CC0-1.0",
        "Unlicense", "AGPL-3.0-only", "AGPL-3.0-or-later", "GPL-3.0-only", "GPL-3.0-or-later", "GPL-2.0-or-later",
        "LGPL-2.1-or-later", "LGPL-3.0-only", "LGPL-3.0-or-later")) allow(id)
    allowUrl("https://www.gnu.org/licenses/agpl-3.0.html") { because("MuPDF names the GNU AGPL v3 by its address") }
    allowUrl("http://luaj.sourceforge.net/license.txt") { because("LuaJ names its MIT licence by its address") }
    bundleAndroidAsset.set(true)
}

/**
 * What the About screen shows besides licensee's list: the commit the app was built from (its source code), the
 * app's licence, the native libraries' licences, and the NOTICE files of the Apache-licensed libraries (packaging
 * drops them from the APK, and the Apache licence asks for them to be shown).
 */
abstract class AboutAssets : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val jars: ConfigurableFileCollection
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val appLicense: RegularFileProperty
    /** The GPL's text, for Piper (whose code the app's Piper runner follows), from espeak-ng's copy. */
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val gplLicense: RegularFileProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val nativeList: RegularFileProperty
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val nativeLicenses: ConfigurableFileCollection
    @get:Internal abstract val root: DirectoryProperty
    @get:Input abstract val commit: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun run() {
        val out = output.get().asFile.apply { deleteRecursively(); mkdirs() }
        val about = File(out, "about").apply { mkdirs() }
        File(about, "build.json").writeText(JsonOutput.toJson(mapOf("commit" to commit.get())))
        File(out, "licenses").mkdirs()
        appLicense.get().asFile.copyTo(File(out, "licenses/AGPL-3.0-or-later.txt"))
        gplLicense.get().asFile.copyTo(File(out, "licenses/GPL-3.0-or-later.txt"))
        @Suppress("UNCHECKED_CAST")
        val list = JsonSlurper().parse(nativeList.get().asFile) as List<Map<String, Any>>
        val native = list.mapIndexed { i, e ->
            File(root.get().asFile, "${e["path"]}/${e["license"]}").copyTo(File(about, "native-$i.txt"))
            mapOf("name" to e["name"], "version" to e["version"], "spdx" to e["spdx"], "url" to e["url"], "note" to e["note"],
                "text" to "about/native-$i.txt")
        }
        File(about, "native.json").writeText(JsonOutput.toJson(native))
        // NOTICE files, each once, under the library they came from
        val notices = linkedMapOf<String, MutableList<String>>()
        for (jar in jars.files.sortedBy { it.name }) {
            if (!jar.isFile || !jar.name.endsWith(".jar")) continue
            ZipFile(jar).use { zip ->
                for (entry in zip.entries()) {
                    val name = entry.name.substringAfterLast('/').uppercase()
                    if (entry.isDirectory || !name.startsWith("NOTICE")) continue
                    val text = zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8).trim()
                    if (text.isNotEmpty()) notices.getOrPut(text) { mutableListOf() } += jar.nameWithoutExtension
                }
            }
        }
        File(about, "notices.txt").writeText(notices.entries.joinToString("\n\n") { (text, from) -> "${from.joinToString(", ")}:\n\n$text" } + "\n")
    }
}

val gitCommit: Provider<String> = providers.environmentVariable("GITHUB_SHA").orElse(
    providers.exec {
        commandLine("git", "rev-parse", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { it.trim().ifEmpty { "unknown" } }
)

/**
 * Booklark's own ONNX Runtime, built from source by native/onnxruntime/build.sh with only the operators our models use
 * and without telemetry, for each ABI the app has: taken from native/onnxruntime/out/<abi> (or the folder given with
 * -PbooklarkOnnxRuntime), and packaged in place of the Maven library's, with the JNI library built against it (the
 * Maven library's own needs NNAPI, which ours leaves out). The Maven library's Java classes, of the same version, stay.
 */
abstract class OnnxRuntimeLibs : DefaultTask() {
    @get:Internal abstract val from: DirectoryProperty
    @get:Input abstract val abis: ListProperty<String>
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) val libs: FileCollection
        get() = from.get().asFileTree.matching { NAMES.forEach { include("*/$it") } }
    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction fun copy() {
        val out = output.get().asFile.apply { deleteRecursively() }
        for (abi in abis.get()) for (name in NAMES) {
            val lib = from.file("$abi/$name").get().asFile
            if (!lib.isFile) throw GradleException(
                "No $lib. Booklark's ONNX Runtime is built from source (an hour or more the first time): " +
                    "native/onnxruntime/build.sh $abi <work folder> ${lib.parent}, or give the folder that has " +
                    "<abi>/$name with -PbooklarkOnnxRuntime=<folder>"
            )
            lib.copyTo(File(out, "$abi/$name"))
        }
    }

    companion object {
        val NAMES = listOf("libonnxruntime.so", "libonnxruntime4j_jni.so")
    }
}

/** Fails the build when an APK doesn't carry the libraries [OnnxRuntimeLibs] put in, byte for byte. */
abstract class CheckOnnxRuntime : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val apks: DirectoryProperty
    @get:Internal abstract val loader: Property<com.android.build.api.variant.BuiltArtifactsLoader>
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val libs: DirectoryProperty
    @get:OutputFile abstract val stamp: RegularFileProperty

    @TaskAction fun check() {
        val built = loader.get().load(apks.get()) ?: throw GradleException("No APK in ${apks.get()}")
        for (apk in built.elements) ZipFile(apk.outputFile).use { zip ->
            val abis = libs.get().asFile.listFiles().orEmpty().filter { it.isDirectory }
            for (abi in abis) for (name in OnnxRuntimeLibs.NAMES) {
                val entry = zip.getEntry("lib/${abi.name}/$name")
                    ?: throw GradleException("${apk.outputFile} has no $name for ${abi.name}")
                val packed = zip.getInputStream(entry).use { it.readBytes() }
                if (!packed.contentEquals(File(abi, name).readBytes())) throw GradleException(
                    "${apk.outputFile} carries another $name for ${abi.name} than Booklark's (Maven's, with every " +
                        "operator and its telemetry, or a JNI library that needs them?): packaging.jniLibs.pickFirsts " +
                        "no longer takes the app's own first"
                )
            }
        }
        stamp.get().asFile.writeText("checked\n")
    }
}

/**
 * Checks the Play bundle: bundletool (the one the Android plugin builds it with) finds it valid, every file in it is
 * signed (the signer is printed: the upload key, or the debug key without CI's secrets), and it carries Booklark's own
 * ONNX Runtime, as the APK does. scripts/check-16k-pages.py checks its native libraries' pages.
 */
abstract class CheckBundle : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val bundle: RegularFileProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val libs: DirectoryProperty
    @get:OutputFile abstract val stamp: RegularFileProperty

    @TaskAction fun check() {
        val aab = bundle.get().asFile
        com.android.tools.build.bundletool.commands.ValidateBundleCommand.builder().setBundlePath(aab.toPath()).build().execute()
        val signers = sortedSetOf<String>()
        JarFile(aab, true).use { jar ->
            for (entry in jar.entries().asSequence()) {
                if (entry.isDirectory || entry.name.startsWith("META-INF/")) continue
                // reading an entry to its end checks it against its signed digest
                jar.getInputStream(entry).use { it.readBytes() }
                val by = entry.codeSigners ?: throw GradleException("$aab: ${entry.name} isn't signed")
                for (signer in by) {
                    val cert = signer.signerCertPath.certificates.first() as X509Certificate
                    val sha = MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }
                    signers += "${cert.subjectX500Principal.name} (SHA-256 $sha)"
                }
            }
            val abis = libs.get().asFile.listFiles().orEmpty().filter { it.isDirectory }
            for (abi in abis) for (name in OnnxRuntimeLibs.NAMES) {
                val entry = jar.getEntry("base/lib/${abi.name}/$name") ?: throw GradleException("$aab has no $name for ${abi.name}")
                if (!jar.getInputStream(entry).use { it.readBytes() }.contentEquals(File(abi, name).readBytes()))
                    throw GradleException("$aab carries another $name for ${abi.name} than Booklark's")
            }
        }
        logger.lifecycle("${aab.name}: valid; signed by ${signers.joinToString("; ")}")
        stamp.get().asFile.writeText(signers.joinToString("\n", postfix = "\n"))
    }
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val ort = tasks.register<OnnxRuntimeLibs>("onnxRuntime${name}Libs") {
            from.set(providers.gradleProperty("booklarkOnnxRuntime").map { layout.projectDirectory.dir(it) }
                .orElse(rootProject.layout.projectDirectory.dir("native/onnxruntime/out")))
            abis.set(android.defaultConfig.ndk.abiFilters.sorted())
        }
        variant.sources.jniLibs?.addGeneratedSourceDirectory(ort, OnnxRuntimeLibs::output)
        val checkOrt = tasks.register<CheckOnnxRuntime>("checkOnnxRuntime$name") {
            apks.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.APK))
            loader.set(variant.artifacts.getBuiltArtifactsLoader())
            libs.set(ort.flatMap { it.output })
            stamp.set(layout.buildDirectory.file("onnxruntime/${variant.name}-checked"))
        }
        tasks.matching { it.name == "assemble$name" }.configureEach { dependsOn(checkOrt) }
        val checkBundle = tasks.register<CheckBundle>("checkBundle$name") {
            bundle.set(variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.BUNDLE))
            libs.set(ort.flatMap { it.output })
            stamp.set(layout.buildDirectory.file("bundle/${variant.name}-checked"))
        }
        tasks.matching { it.name == "bundle$name" }.configureEach { finalizedBy(checkBundle) }
        val task = tasks.register<AboutAssets>("about${name}Assets") {
            jars.from(configurations.named("${variant.name}RuntimeClasspath").map { cfg ->
                cfg.incoming.artifactView {
                    attributes { attribute(Attribute.of("artifactType", String::class.java), "android-classes-jar") }
                    lenient(true)
                }.files
            })
            appLicense.set(rootProject.layout.projectDirectory.file("LICENSE"))
            gplLicense.set(rootProject.layout.projectDirectory.file("native/third_party/espeak-ng/COPYING"))
            nativeList.set(rootProject.layout.projectDirectory.file("native/third_party/licenses.json"))
            @Suppress("UNCHECKED_CAST")
            val list = JsonSlurper().parse(rootProject.file("native/third_party/licenses.json")) as List<Map<String, Any>>
            nativeLicenses.from(list.map { rootProject.file("${it["path"]}/${it["license"]}") })
            root.set(rootProject.layout.projectDirectory)
            commit.set(gitCommit)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, AboutAssets::output)
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":native"))
    implementation(project(":mods"))
    implementation(project(":voices"))
    // text recognition, for reading aloud the pages that are pictures
    implementation(project(":vision"))
    // translation on the phone: Firefox's models, run by Bergamot (its library is built by :native)
    implementation(project(":translate"))
    // on-device voices: Supertonic's models run on ONNX Runtime
    implementation(libs.onnxruntime.android)
    // scanning pages with the camera
    implementation(libs.camera.core)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.exifinterface)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    implementation(libs.core.ktx)
    implementation(libs.documentfile)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.work.runtime)
    implementation(libs.coil.compose)

    implementation(libs.mupdf.fitz)
    implementation(libs.commons.compress)
    implementation(libs.xz)

    // reading aloud: the media session (notification, lock screen, headset buttons), online voices
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.rule)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.coroutines.test)
}
