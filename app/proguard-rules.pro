# Keep readable stack traces for Google Play Console crash reports
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Android components registered in AndroidManifest.xml
-keep public class com.cerniera.dorso.DorsoApp { *; }
-keep public class com.cerniera.dorso.MainActivity { *; }
-keep public class com.cerniera.dorso.ReaderActivity { *; }
-keep public class com.cerniera.dorso.SignInActivity { *; }
-keep public class com.cerniera.dorso.Nightstand { *; }
-keep public class com.cerniera.dorso.NightstandLook { *; }
-keep public class com.cerniera.dorso.ReadingProvider { *; }

# Keep Jetpack WindowManager reflection / sidecar adapters
-keep class androidx.window.** { *; }
-dontwarn androidx.window.**

# Keep jsoup & readability4j internals used for HTML article extraction
-keep class org.jsoup.** { *; }
-keep class net.dankito.readability4j.** { *; }
-dontwarn org.jsoup.**
-dontwarn net.dankito.readability4j.**

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
