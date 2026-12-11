# Keep PICO Spatial SDK entry points and runtime classes under R8 full mode
-keep class com.pico.spatial.** { *; }
-keep class io.nsh.spatial.pico.** { *; }
-dontwarn com.pico.spatial.**
