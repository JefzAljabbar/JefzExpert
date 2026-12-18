# Kode aplikasi tidak diubah R8 (aman); library tetap dioptimalkan.
-keep class com.jefz.crossover.** { *; }
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod
-keepclassmembers enum * { public static **[] values(); public static ** valueOf(java.lang.String); }
-dontwarn **
