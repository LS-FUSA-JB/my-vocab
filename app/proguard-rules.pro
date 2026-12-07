# ProGuard / R8 rules for MyVocab Release
-keepattributes *Annotation*,JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep class com.myvocab.app.MainActivity$AndroidBridge { *; }
-keep class com.myvocab.app.TtsPlaybackService { *; }
