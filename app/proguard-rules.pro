# Kotlinx serialization: backup payloads and Navigation 3 keys are restored reflectively.
-keepattributes *Annotation*, InnerClasses, EnclosingMethod, Signature, Exceptions
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class app.curetto.player.**$$serializer { *; }
-keepclassmembers class app.curetto.player.** {
    *** Companion;
}
-keepclasseswithmembers class app.curetto.player.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class app.curetto.player.** { *; }

# Hilt / Dagger generated components and injected entry points.
-keep class dagger.hilt.** { *; }
-keep class javax.inject.** { *; }
-keep class dagger.internal.** { *; }
-keep class * extends dagger.hilt.android.internal.managers.ViewComponentManager$FragmentContextWrapper { *; }
-keepclasseswithmembers class * {
    @javax.inject.Inject <init>(...);
}

# Room 3 (androidx.room3) generated database/DAO implementations.
-keep class androidx.room3.** { *; }
-dontwarn androidx.room3.**
-keep class app.curetto.player.core.database.** { *; }

# Media3 session service and notification/controller callbacks.
-keep class androidx.media3.session.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.common.** { *; }
-keep class app.curetto.player.core.playback.** { *; }
-dontwarn org.checkerframework.**
-dontwarn com.google.errorprone.annotations.**

# WorkManager instantiates the periodic scan worker reflectively by class name.
-keep class app.curetto.player.core.scanner.ScanWorker* { *; }

# Domain snapshot models are serialized into play events and playlists.
-keep class app.curetto.player.core.model.** { *; }
-keep class app.curetto.player.core.scanner.backup.** { *; }
