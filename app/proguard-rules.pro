-keep class com.samgoldsteinm.kestrellab.emulation.Native { *; }
-keep class com.samgoldsteinm.kestrellab.emulation.GameFiles { *; }
-keep interface com.samgoldsteinm.kestrellab.emulation.Room { *; }
-keepclassmembers class * implements com.samgoldsteinm.kestrellab.emulation.Room { *; }
# Native code calls these by name: RetroAchievements' answers (host.cpp), and SDL 2's Java side, which touchHLE's
# SDL calls into for old iPhone games (SDL's own Android project keeps them the same way).
-keep class com.samgoldsteinm.kestrellab.emulation.Achievements { *; }
-keep,includedescriptorclasses class org.libsdl.app.** { *; }
-keep class com.samgoldsteinm.kestrellab.emulation.OldIphoneActivity { *; }
