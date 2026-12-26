# Preserve annotation/generic metadata required by kotlinx.serialization, Hilt, and Room 3.
# Hilt, Room 3, Media3, and kotlinx.serialization ship consumer ProGuard rules inside their AARs;
# avoid blanket package keep rules so R8 full mode can shrink and optimize unused code.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature, Exceptions

# WorkManager instantiates the periodic scan worker reflectively by class name.
-keep class app.curetto.player.core.scanner.ScanWorker { *; }

# Keep Media3 optional annotation warnings quiet.
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.annotations.**

# Add-on contract models are exchanged with companion packages via kotlinx.serialization.
-keep class app.curetto.addon.api.** { *; }
-keepclassmembers class app.curetto.addon.api.** { *; }
-keep,allowobfuscation,allowshrinking class kotlinx.serialization.** { *; }
