# R8 for the release build: the libraries are cut down to what Booklark uses and optimised.

# Booklark is open source (AGPL): names are kept, so crash reports read as the source does.
-dontobfuscate

# Booklark's own code stays whole: its native libraries, kotlinx.serialization, Room, WorkManager and the
# emulator tests reach it by name.
-keep class com.brainiac.booklark.** { *; }

# Libraries whose native code reaches their Java classes by name, or that load parts by reflection.
-keep class com.artifex.mupdf.fitz.** { *; }
-keep class ai.onnxruntime.** { *; }
-keep class org.luaj.vm2.* { *; }
-keep class org.luaj.vm2.lib.** { *; }
-keep class org.luaj.vm2.compiler.** { *; }
# LuaJ's script engine and its Lua-to-Java compiler, which Booklark doesn't use, need classes Android lacks
-dontwarn javax.script.**
-dontwarn org.apache.bcel.**

# The emulator tests run on the release build too (CI), and call these libraries directly
-keep class kotlin.** { *; }
-keep class kotlinx.coroutines.** { *; }
-keep class androidx.work.** { *; }
-keep class androidx.concurrent.futures.** { *; }
-keep class org.apache.commons.compress.archivers.sevenz.SevenZOutputFile { *; }
-keep class org.apache.commons.compress.archivers.tar.TarArchiveOutputStream { *; }
