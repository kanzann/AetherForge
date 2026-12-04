# Aether Forge R8 / obfuscation rules.
# R8 renames and shrinks the code so the APK is hard to read or modify. These
# keep rules protect the few places that must keep their names.

# Keep line numbers so a crash report still points at a line; hide the original
# source file name.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Components named in the manifest (AGP keeps these too; explicit is safe).
-keep class com.aetherforge.app.MainActivity { *; }
-keep class com.aetherforge.app.PackageInstallReceiver { *; }
-keep class com.aetherforge.app.BootLaunchReceiver { *; }
-keep class com.aetherforge.app.TransferKeepAliveService { *; }
-keep class com.aetherforge.app.WorkKeepAliveService { *; }

# Reflection into the Android framework for ADB/system properties.
-keep class android.os.SystemProperties { *; }

# commons-compress and xz auto-detect optional compressors through reflection and
# service loaders that this app does not bundle. Keep what is here and silence the
# warnings about the parts that are not.
-keep class org.tukaani.xz.** { *; }
-dontwarn org.tukaani.xz.**
-dontwarn org.apache.commons.compress.**
-dontwarn org.brotli.**
-dontwarn com.github.luben.zstd.**
