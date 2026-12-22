# Keep Nothing Phone (4a) Glyph Matrix SDK classes accessed via reflection in GlyphBridge
-keep class com.nothing.ketchum.** { *; }
-keep class com.nothing.thirdparty.** { *; }
-dontwarn com.nothing.ketchum.**
-dontwarn com.nothing.thirdparty.**

# Keep Android audio DSP effect classes (LoudnessEnhancer + DynamicsProcessing)
-keep class android.media.audiofx.LoudnessEnhancer { *; }
-keep class android.media.audiofx.DynamicsProcessing { *; }
-keep class android.media.audiofx.DynamicsProcessing$** { *; }
