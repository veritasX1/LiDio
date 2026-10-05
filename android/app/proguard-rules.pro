# Release builds (R8): what is reached by reflection or from native code keeps its name and shape.
# 05.10.2026: playing crashed at once in 0.3b – commons-compress creates its zip extra fields by reflection
# ("class … is not a concrete class") while youtubedl-android unpacks Python/FFmpeg.
-keep class org.apache.commons.compress.** { *; }
-dontwarn org.apache.commons.compress.**
-keep class com.yausername.** { *; }
-dontwarn com.yausername.**
-keep class com.fasterxml.jackson.** { *; }
-dontwarn com.fasterxml.jackson.**
# LiDio's own native parts (FFmpeg tags, Milkdrop): JNI finds classes and methods by name.
-keepclasseswithmembers class io.github.veritasx1.lidio.** { native <methods>; }
-keep class io.github.veritasx1.lidio.Ffmpeg* { *; }
-keep class io.github.veritasx1.lidio.Milk* { *; }
