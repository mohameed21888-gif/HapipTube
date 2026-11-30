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
