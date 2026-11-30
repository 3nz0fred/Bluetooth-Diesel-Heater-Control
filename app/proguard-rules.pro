# R8 / release rules for Bluetooth Diesel Heater Control.

# kotlinx.serialization: SavedProgramme, EngineState, config, usage and the rest of core are @Serializable.
# A stripped or renamed serializer would silently break resuming a programme after the app is killed.
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontnote kotlinx.serialization.**
-keepclassmembers @kotlinx.serialization.Serializable class ** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
    static ** INSTANCE;
    *** $serializer;
}
-keep,includedescriptorclasses class com.dieselheater.**$$serializer { *; }
-keepclassmembers class com.dieselheater.** {
    *** Companion;
}
-keepclasseswithmembers class com.dieselheater.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep @kotlinx.serialization.Serializable class com.dieselheater.** { *; }

# Android components are named in the manifest; the shrinker keeps them, this is belt and braces
-keep class com.dieselheater.app.service.HeaterService { *; }
-keep class com.dieselheater.app.MainActivity { *; }
-keep class com.dieselheater.app.HeaterApp { *; }

# keep stack traces readable
-keepattributes SourceFile, LineNumberTable
