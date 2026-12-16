-keep class com.samgoldsteinm.kestrellab.emulation.Native { *; }
-keep class com.samgoldsteinm.kestrellab.emulation.GameFiles { *; }
-keep interface com.samgoldsteinm.kestrellab.emulation.Room { *; }
-keepclassmembers class * implements com.samgoldsteinm.kestrellab.emulation.Room { *; }
# The 3DS decryption library (n3ds_jni.cpp) calls its progress back by name.
-keep class com.samgoldsteinm.kestrellab.library.N3dsCrypto { *; }
-keep interface com.samgoldsteinm.kestrellab.library.N3dsCrypto$Progress { *; }
-keepclassmembers class * implements com.samgoldsteinm.kestrellab.library.N3dsCrypto$Progress { *; }
# Native code calls these by name: RetroAchievements' answers (host.cpp), and SDL 2's Java side, which touchHLE's
# SDL calls into for old iPhone games (SDL's own Android project keeps them the same way).
-keep class com.samgoldsteinm.kestrellab.emulation.Achievements { *; }
-keep,includedescriptorclasses class org.libsdl.app.** { *; }
-keep class com.samgoldsteinm.kestrellab.emulation.OldIphoneActivity { *; }
# Apache Commons Compress names packers it can use when they are there; Kestrel Lab uses none of these.
-dontwarn com.github.luben.zstd.**
-dontwarn org.brotli.dec.**
-dontwarn org.objectweb.asm.**
-dontwarn io.airlift.compress.**
