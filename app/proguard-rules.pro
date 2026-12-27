# Keep Room entities and kotlinx.serialization DTOs if minification is enabled later.
-keepattributes *Annotation*
-keepclassmembers class com.wordwhisper.data.remote.dto.** { *; }
