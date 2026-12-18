package com.samgoldsteinm.kestrellab.emulation

import android.os.Build
import com.samgoldsteinm.kestrellab.KestrelApp
import com.samgoldsteinm.kestrellab.library.GameSystem
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * The consoles marked experimental (GameSystem.experimental). Their emulators are built apart and are only in the builds
 * that have them, for 64-bit ARM only: without one, the console still lists its games and says plainly why they can't start.
 */
object Experimental {
    private const val ARM = "arm64-v8a"
    private val here = ConcurrentHashMap<String, Boolean>()

    /** For the self-test only: the CI's device translates ARM code, enough to open these emulators there. */
    @Volatile var translated = false

    /**
     * Whether lib<core>_libretro.so came with this build for 64-bit ARM: unpacked beside the app, or inside the APK, where the
     * cores stay. Looked for once. Off the main thread the first time.
     */
    fun coreHere(core: String): Boolean = here.getOrPut(core) {
        val name = "lib${core}_libretro.so"
        val info = KestrelApp.context.applicationInfo
        File(info.nativeLibraryDir, name).isFile || (listOf(info.sourceDir) + info.splitSourceDirs.orEmpty()).any { apk ->
            runCatching { java.util.zip.ZipFile(apk).use { zip -> zip.getEntry("lib/$ARM/$name") != null } }.getOrDefault(false)
        }
    }

    /** Null when this console's games can start here, else why not, in words for the player. */
    fun unavailable(system: GameSystem): String? {
        if (!system.experimental) return null
        return sentence(system.label, coreHere(system.core), translated || Build.SUPPORTED_ABIS.firstOrNull() == ARM)
    }

    /** Kept apart from the device, so the tests can read it. */
    fun sentence(console: String, inBuild: Boolean, arm: Boolean): String? = when {
        !inBuild -> "The $console emulator isn't included in this build of Kestrel Lab, so its games can't start yet. They stay in your library."
        !arm -> "The $console emulator needs a phone or tablet with a 64-bit ARM processor, and this device has another kind. Your games stay in your library."
        else -> null
    }

    /** The word shown beside these consoles. */
    const val LABEL = "Experimental"
}
