pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    // Each plugin is taken from its own module, not through its "marker": Gradle looks for a marker's jar, which
    // doesn't exist, and asks Maven Central again once a day has passed, even with every file cached. When Maven
    // Central answered that with "too many requests", the retries in gradle.properties kept CI's first Gradle run
    // waiting without a word for half an hour and more.
    resolutionStrategy {
        eachPlugin {
            val module = when (requested.id.id) {
                "com.android.application", "com.android.library" -> "com.android.tools.build:gradle"
                "org.jetbrains.kotlin.jvm" -> "org.jetbrains.kotlin:kotlin-gradle-plugin"
                "org.jetbrains.kotlin.plugin.compose" -> "org.jetbrains.kotlin:compose-compiler-gradle-plugin"
                "org.jetbrains.kotlin.plugin.serialization" -> "org.jetbrains.kotlin:kotlin-serialization"
                "com.google.devtools.ksp" -> "com.google.devtools.ksp:symbol-processing-gradle-plugin"
                "io.github.takahirom.roborazzi" -> "io.github.takahirom.roborazzi:roborazzi-gradle-plugin"
                "app.cash.licensee" -> "app.cash.licensee:licensee-gradle-plugin"
                else -> null
            }
            val version = requested.version
            if (module != null && version != null) useModule("$module:$version")
        }
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // CI: Robolectric's native runtime (165 MB) from a local Maven repository kept between runs
        // (.github/scripts/robolectric-files.sh); any version not there still comes from Maven Central
        providers.gradleProperty("booklarkLocalMaven").orNull?.let { local ->
            maven(java.io.File(local).toURI()) {
                content { includeModule("org.robolectric", "nativeruntime-dist-compat") }
            }
        }
        google()
        mavenCentral()
        // MuPDF's Android library (fitz) is published by Artifex here
        maven("https://maven.ghostscript.com") {
            content { includeGroup("com.artifex.mupdf") }
        }
    }
}

rootProject.name = "booklark"
include(":core", ":native", ":mods", ":voices", ":vision", ":translate", ":app")
