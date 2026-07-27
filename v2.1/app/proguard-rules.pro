# BLE
-keep class android.bluetooth.** { *; }
-dontwarn android.bluetooth.**

# MPAndroidChart
-keep class com.github.mikephil.charting.** { *; }
-dontwarn com.github.mikephil.charting.**

# Kotlin
-keepkotlin
-keepclassmembers class * {
    @androidx.annotation.Keep *;
}