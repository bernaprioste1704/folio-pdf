# PDFBox looks up fonts, filters and security handlers by class name.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
# PDFium calls back into these from native code.
-keep class io.legere.pdfiumandroid.** { *; }
# ML Kit finds its parts by name at start-up; without these, text recognition fails in release builds only.
-keep class * implements com.google.firebase.components.ComponentRegistrar { <init>(); }
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.internal.mlkit_** { *; }
