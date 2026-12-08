import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.process.ExecOperations
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.library)
}

// The app's own native code: CLD2 (language identification), libarchive (RAR) and espeak-ng (phonemes for Piper's
// voices) in booklark_native, Firefox's translator (Bergamot, Marian) in booklark_translate, and ncnn running
// Real-ESRGAN's models in booklark_upscale, from the git submodules in third_party/. Built for the same ABIs as the
// app, with 16 KB pages.
android {
    namespace = "com.brainiac.booklark.nativelib"
    compileSdk {
        version = release(37) { minorApiLevel = 1 }
    }
    ndkVersion = "29.0.14206865"

    defaultConfig {
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static")
                // only the app's three libraries, not the programs some third-party folders define (SentencePiece's)
                targets += listOf("booklark_native", "booklark_translate", "booklark_upscale")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "4.1.2"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

/**
 * The data espeak-ng reads (phoneme tables and dictionaries), compiled from the submodule's own sources by a build of
 * espeak-ng for this machine, as Piper 1.9 compiles it (the same options, and its fix to the Kyrgyz phoneme table),
 * so it is byte for byte the data Piper's voices were trained with. Only the dictionaries the app's Piper voices use
 * are kept (piper-voices.json), with `voices.json` saying which each espeak-ng voice needs, and `VERSION` a digest of
 * the whole, so the app knows when its unpacked copy is out of date.
 */
abstract class EspeakData : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Internal abstract val source: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val catalog: RegularFileProperty
    @get:Input abstract val cmake: Property<String>
    @get:Input abstract val ninja: Property<String>
    @get:OutputDirectory abstract val output: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations
    @get:Inject abstract val files: FileSystemOperations

    @TaskAction fun run() {
        val work = temporaryDir.apply { deleteRecursively(); mkdirs() }
        val src = File(work, "src")
        files.copy { from(source); into(src); exclude(".git", "tests/**", "docs/**") }
        // Piper's fix: five Kyrgyz consonants have an `ipa` line repeating their ASCII name, so they came out as letters
        val kyrgyz = File(src, "phsource/ph_kyrgyz")
        var ph = kyrgyz.readText()
        for (m in listOf("tS", "dZ", "S", "N", "X")) ph = ph.replace("\n  ipa $m\n", "\n")
        kyrgyz.writeText(ph)
        val build = File(work, "build")
        exec.exec {
            commandLine(cmake.get(), "-S", src.path, "-B", build.path, "-G", "Ninja", "-DCMAKE_MAKE_PROGRAM=${ninja.get()}",
                "-DCMAKE_BUILD_TYPE=Release", "-DENABLE_TESTS=OFF", "-DUSE_ASYNC=OFF", "-DUSE_MBROLA=OFF",
                "-DUSE_LIBSONIC=OFF", "-DUSE_LIBPCAUDIO=OFF", "-DUSE_KLATT=OFF", "-DUSE_SPEECHPLAYER=OFF",
                // espeak-ng's CMake fetches sonic from the network unless it is told sonic is there; it isn't used
                "-DSONIC_LIB=unused", "-DSONIC_INC=unused", "-DEXTRA_cmn=ON", "-DEXTRA_ru=ON")
        }
        exec.exec { commandLine(cmake.get(), "--build", build.path) }
        val data = File(build, "espeak-ng-data")

        // which dictionaries each voice reads: its `dictionary` line, else its language before any '-'; English too,
        // which espeak-ng switches to for words in Latin letters
        @Suppress("UNCHECKED_CAST")
        val voices = ((JsonSlurper().parse(catalog.get().asFile) as Map<String, Any>)["voices"] as List<Map<String, Any>>)
            .map { it["espeak"] as String }.toSortedSet()
        val langs = File(data, "lang").walkTopDown().filter { it.isFile }.associateBy { it.name.lowercase() }
        val needs = voices.associateWith { voice ->
            val file = langs[voice.lowercase()] ?: throw GradleException("espeak-ng has no voice $voice")
            val lines = file.readLines().map { it.trim().split(Regex("\\s+")) }
            val dict = lines.firstOrNull { it[0] == "dictionary" }?.getOrNull(1)
                ?: lines.first { it[0] == "language" }[1].substringBefore('-')
            listOf("en", dict).distinct().map { "${it}_dict" }
        }

        val out = File(output.get().asFile.apply { deleteRecursively() }, "espeak-ng-data").apply { mkdirs() }
        val kept = listOf("phondata", "phonindex", "phontab", "intonations") + needs.values.flatten().distinct().sorted()
        for (name in kept) File(data, name).copyTo(File(out, name))
        File(data, "lang").copyRecursively(File(out, "lang"))
        File(out, "voices.json").writeText(JsonOutput.toJson(needs))
        val digest = MessageDigest.getInstance("SHA-256")
        out.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(out).path }.forEach {
            digest.update(it.relativeTo(out).path.toByteArray()); digest.update(it.readBytes())
        }
        File(out, "VERSION").writeText(digest.digest().joinToString("") { "%02x".format(it) } + "\n")
    }
}

/**
 * Real-ESRGAN's compact models (BSD-3-Clause, from the assets of its release v0.2.5.0) for making pictures larger:
 * each `.pth` downloaded once, checked against its SHA-256, and turned into ncnn's format by
 * `scripts/real-esrgan-to-ncnn.py`, which reads it without torch (so nothing in it can run). [assets] gets them in half
 * precision, as `upscale/<name>.param` and `.bin`, for the app; [reference] in single precision, for the tests.
 */
abstract class UpscaleModels : DefaultTask() {
    /** name -> "url sha256" */
    @get:Input abstract val models: MapProperty<String, String>
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val script: RegularFileProperty
    @get:Input abstract val python: Property<String>
    @get:Internal abstract val downloads: DirectoryProperty
    @get:OutputDirectory abstract val assets: DirectoryProperty
    @get:OutputDirectory abstract val reference: DirectoryProperty
    @get:Inject abstract val exec: ExecOperations

    @TaskAction fun run() {
        val got = downloads.get().asFile.apply { mkdirs() }
        val out = File(assets.get().asFile.apply { deleteRecursively() }, "upscale").apply { mkdirs() }
        val fp32 = reference.get().asFile.apply { deleteRecursively(); mkdirs() }
        for ((name, source) in models.get()) {
            val (url, sha) = source.split(" ")
            val file = File(got, url.substringAfterLast('/'))
            if (!file.isFile || sha256(file) != sha) {
                val part = File(got, file.name + ".part")
                URI(url).toURL().openStream().use { input -> part.outputStream().use { input.copyTo(it) } }
                val found = sha256(part)
                if (found != sha) {
                    part.delete()
                    throw GradleException("$url: SHA-256 $found, expected $sha")
                }
                part.renameTo(file)
            }
            exec.exec { commandLine(python.get(), "-I", script.get().asFile.path, file.path, File(out, name).path) }
            exec.exec { commandLine(python.get(), "-I", script.get().asFile.path, file.path, File(fp32, name).path, "--fp32") }
        }
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

val upscaleModels = tasks.register<UpscaleModels>("upscaleModels") {
    group = "build"
    description = "Fetches Real-ESRGAN's compact models and turns them into ncnn's format"
    val release = "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0"
    models.put("faithful", "$release/realesr-animevideov3.pth b8a8376811077954d82ca3fcf476f1ac3da3e8a68a4f4d71363008000a18b75d")
    models.put("sharp", "$release/realesr-general-x4v3.pth 8dc7edb9ac80ccdc30c3a5dca6616509367f05fbc184ad95b731f05bece96292")
    script.set(rootProject.layout.projectDirectory.file("scripts/real-esrgan-to-ncnn.py"))
    python.set("python3")
    downloads.set(layout.buildDirectory.dir("upscale/downloads"))
    assets.set(layout.buildDirectory.dir("upscale/assets"))
    reference.set(layout.buildDirectory.dir("upscale/fp32"))
}

androidComponents {
    onVariants { variant ->
        val name = variant.name.replaceFirstChar { it.uppercase() }
        val task = tasks.register<EspeakData>("espeak${name}Data") {
            val root = rootProject.layout.projectDirectory
            source.set(root.dir("native/third_party/espeak-ng"))
            sources.from(fileTree(root.dir("native/third_party/espeak-ng")) {
                include("CMakeLists.txt", "cmake/**", "src/**", "phsource/**", "dictsource/**", "espeak-ng-data/**")
            })
            catalog.set(root.file("voices/src/main/resources/piper-voices.json"))
            val sdk = androidComponents.sdkComponents.sdkDirectory.get().asFile
            cmake.set(File(sdk, "cmake/4.1.2/bin/cmake").path)
            ninja.set(File(sdk, "cmake/4.1.2/bin/ninja").path)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(task, EspeakData::output)
        variant.sources.assets?.addGeneratedSourceDirectory(upscaleModels, UpscaleModels::assets)
    }
}
