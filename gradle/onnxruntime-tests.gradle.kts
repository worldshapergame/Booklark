// Applied by the modules whose tests run models (:voices, :vision). When BOOKLARK_ORT names the folder that
// native/onnxruntime/build.sh built Booklark's own ONNX Runtime into for this machine (`build.sh host <work> <folder>`),
// the tests load that library in place of the Maven jar's, so the operators the app keeps are checked with the real
// models. The Java classes and their JNI library stay the jar's, of the same version.

val ort = System.getenv("BOOKLARK_ORT").orEmpty()

val ortNative = tasks.register<Sync>("ortNative") {
    description = "Puts Booklark's ONNX Runtime beside the jar's JNI library, for the tests"
    val os = System.getProperty("os.name").lowercase().let { if (it.startsWith("mac")) "osx" else if (it.startsWith("win")) "win" else "linux" }
    val arch = System.getProperty("os.arch").let { if (it == "amd64" || it == "x86_64") "x64" else "aarch64" }
    val jni = System.mapLibraryName("onnxruntime4j_jni")
    from(File(ort)) { include(System.mapLibraryName("onnxruntime")) }
    from(configurations.named("testRuntimeClasspath").map { runtime ->
        runtime.filter { it.name.matches(Regex("onnxruntime-[0-9.]+\\.jar")) }.map { zipTree(it) }
    }) {
        include("ai/onnxruntime/native/$os-$arch/$jni")
        eachFile { path = name }
    }
    includeEmptyDirs = false
    into(layout.buildDirectory.dir("ort-native"))
}

tasks.named<Test>("test") {
    inputs.property("BOOKLARK_ORT", ort)
    if (ort.isNotEmpty()) {
        dependsOn(ortNative)
        inputs.files(ortNative)
        systemProperty("onnxruntime.native.path", layout.buildDirectory.dir("ort-native").get().asFile.path)
    }
}
