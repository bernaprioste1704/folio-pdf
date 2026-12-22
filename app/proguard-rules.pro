# PDFBox looks up fonts, filters and security handlers by class name.
-keep class com.tom_roush.** { *; }
-dontwarn com.tom_roush.**
-dontwarn com.gemalto.jp2.**
-dontwarn org.bouncycastle.**
-keep class org.bouncycastle.jcajce.provider.** { *; }
-keep class org.bouncycastle.jce.provider.** { *; }
# PDFium calls back into these from native code.
-keep class io.legere.pdfiumandroid.** { *; }
