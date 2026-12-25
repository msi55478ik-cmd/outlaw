# Outlaw release shrinking (R8). Keep this list short and explained.

# JNI: pocket_spawn.c exports Java_com_jarves_mh_runtime_NativeSpawn_* — class and method names must survive.
-keep class com.jarves.mh.runtime.NativeSpawn { native <methods>; }
-keepclasseswithmembernames,includedescriptorclasses class * { native <methods>; }

# zstd-jni: its native code looks up Java classes, fields and methods by name.
-keep class com.github.luben.zstd.** { *; }
-dontwarn com.github.luben.zstd.**

# commons-compress: optional codecs we do not ship (xz, brotli, asm, osgi).
-dontwarn org.tukaani.xz.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn org.osgi.**
-dontwarn javax.annotation.**

# Crash reports stay readable: keep file names and line numbers (mapping.txt is archived per release).
-keepattributes SourceFile,LineNumberTable
# No renaming: the person sends raw logs from the phone; readable class names matter more than ~3% size.
-dontobfuscate

# Persisted enum names: prefs, chat JSON and checkpoints store Enum.name and read it back with valueOf().
# Keep every constant (R8 drops constants it never sees constructed, e.g. AndroidIssueSeverity.INFO/WARNING),
# so data written by an older or unminified build always parses the same way.
-keepclassmembers enum com.jarves.mh.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static final ** *;
}

# 0.2.5 item 10b: Vosk calls its native library through JNA, which reflects on these classes.
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keep class org.vosk.** { *; }
-dontwarn java.awt.**
