# Preserve Nothing Glyph Developer Kit classes accessed via reflection by GlyphBridge
-keep class com.nothing.ketchum.** { *; }
-keep class com.nothing.thirdparty.** { *; }
-dontwarn com.nothing.ketchum.**
-dontwarn com.nothing.thirdparty.**
