# Dorso's release build for Google Play: R8 shrinks and optimises everything else.

# The components the manifest names. AAPT keeps these already; stating them here means a rename in
# code can't quietly strip one.
-keep class com.cerniera.dorso.** extends android.app.Activity { <init>(); }
-keep class com.cerniera.dorso.** extends android.app.Application { <init>(); }
-keep class com.cerniera.dorso.** extends android.content.BroadcastReceiver { <init>(); }

# Papers, finishes and the like are saved by name and read back by it
-keepclassmembers enum com.cerniera.dorso.** { *; }
-keepclassmembers enum com.cerniera.kit.** { *; }

# Verbose and debug logging never ships to Play. Warnings and errors stay.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}

# Crash reports read better with line numbers; the source file name itself is hidden.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# The clean text of a page: jsoup and Readability name some of their own parts in text, and jsoup
# points at annotations that never ship
-keep class org.jsoup.** { *; }
-keep class net.dankito.readability4j.** { *; }
-dontwarn org.jsoup.**
-dontwarn org.jspecify.**
-dontwarn javax.annotation.**
-dontwarn org.slf4j.**
