# ============================================================
#  AI Browser 的 R8 规则
# ============================================================

# ---- 关键：Gson 的 TypeToken 依赖泛型签名，R8 默认会裁掉 ----
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

-dontwarn sun.misc.**
-dontwarn com.google.gson.**

-keep,allowobfuscation,allowshrinking class com.google.gson.reflect.TypeToken
-keep,allowobfuscation,allowshrinking class * extends com.google.gson.reflect.TypeToken
-keep class com.google.gson.reflect.TypeToken { *; }
-keep class com.google.gson.stream.** { *; }

# ---- 通过反射读写的 JSON 模型 ----
-keep class com.aibrowser.app.data.** { *; }
-keep class com.aibrowser.app.ai.AiProfile { *; }
-keep class com.aibrowser.app.ai.ChatSession { *; }
-keep class com.aibrowser.app.ai.ApiMessage { *; }
-keep class com.aibrowser.app.ai.ApiToolCall { *; }

# 这些类字段名就是 JSON 的键名，不能被混淆
-keepclassmembers class com.aibrowser.app.data.** {
    <fields>;
}
-keepclassmembers class com.aibrowser.app.ai.AiProfile { <fields>; }
-keepclassmembers class com.aibrowser.app.ai.ChatSession { <fields>; }
-keepclassmembers class com.aibrowser.app.ai.ApiMessage { <fields>; }
-keepclassmembers class com.aibrowser.app.ai.ApiToolCall { <fields>; }

# ---- WebView / JS 桥 ----
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclassmembers class com.aibrowser.app.browser.JsBridge {
    public *;
}

# ---- 无障碍服务由系统通过清单实例化 ----
-keep class com.aibrowser.app.accessibility.AutoAccessibilityService { *; }

# ---- 其它 ----
-dontwarn org.jetbrains.annotations.**
-dontwarn kotlinx.coroutines.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
