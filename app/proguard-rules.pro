-keep class com.motionvault.app.MotionBridge { *; }
-keep class com.motionvault.app.NativeMotionCore { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
