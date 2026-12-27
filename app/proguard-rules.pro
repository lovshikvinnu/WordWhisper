# Preserve metadata attributes needed by Room and kotlinx.serialization.
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Keep sherpa-onnx JNI classes, config objects, callbacks, and native methods intact.
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keepclasseswithmembernames class com.k2fsa.sherpa.onnx.** {
    native <methods>;
}

# Keep kotlinx.serialization DTOs and generated serializers.
-keep,includedescriptorclasses class com.wordwhisper.data.remote.dto.**$$serializer { *; }
-keepclassmembers class com.wordwhisper.data.remote.dto.** {
    *** Companion;
}
-keepclasseswithmembers class com.wordwhisper.data.remote.dto.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class com.wordwhisper.data.remote.dto.** { *; }

# Keep Room database implementations, entities, and DAOs.
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class com.wordwhisper.data.local.entity.** { *; }
-keep @androidx.room.Dao interface * { *; }
