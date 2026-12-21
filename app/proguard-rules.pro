# Keep default Android optimizations. osmdroid uses reflection-free APIs but keep its classes.
-keep class org.osmdroid.** { *; }
-dontwarn org.osmdroid.**
