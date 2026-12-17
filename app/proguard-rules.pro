# ---- NewPipeExtractor (D-009) ----
# First three lines are the rules from NewPipeExtractor's own README ("Rules for NewPipeExtractor").
# The -dontwarn lines cover classes Rhino (its JS engine) references but Android doesn't have
# (java.beans, javax.script, jdk.dynalink): without them R8 aborts with "Missing classes detected".
# NOT yet proven by a real R8 run (no Android build environment here) -- if the first release build
# reports more missing classes, R8 writes the exact rules to app/build/outputs/mapping/release/missing_rules.txt.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.ClassFileWriter
-dontwarn org.mozilla.javascript.tools.**
-dontwarn java.beans.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
-dontwarn javax.annotation.**
-dontwarn com.google.errorprone.annotations.**

# ---- TAndroidLame (D-010): JNI binds to these exact class/method names ----
-keep class com.naman14.androidlame.** { *; }

# ---- Added after the first real release build (BUILD_REPORT 2026-12-03) ----
-keep class org.schabi.newpipe.extractor.** { *; }
-keep class org.jsoup.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keep class kotlin.Metadata { *; }
-keepclassmembers class **$WhenMappings { <fields>; }
-keep class * extends androidx.room.RoomDatabase { void <init>(); }
-keep class com.hapiptube.app.**_Impl { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-dontwarn okhttp3.**
-dontwarn okio.**
-keep class androidx.media3.** { *; }

# ---- Universal engine (Batch 2): youtubedl-android loads its helpers and parses JSON by reflection ----
-keep class com.yausername.** { *; }
-keep class com.fasterxml.jackson.** { *; }
-keepclassmembers class * { @com.fasterxml.jackson.annotation.* *; }
-dontwarn com.fasterxml.jackson.databind.**
-dontwarn java.beans.**
-dontwarn org.apache.commons.compress.**
# Optional classes that jackson / commons-compress mention but the app never uses (R8 would otherwise stop the release build):
-dontwarn org.w3c.dom.**
-dontwarn org.tukaani.xz.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
