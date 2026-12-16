package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** The .deltaskin reader (DeltaSkin.kt), on skins written here: no one else's. */
class DeltaSkinTest {
    private fun skin(info: String, vararg images: String): File {
        val folder = Files.createTempDirectory("skin").toFile()
        File(folder, "info.json").writeText(info)
        images.forEach { File(folder, it).writeBytes(byteArrayOf(1)) }
        return folder
    }

    private fun layout(items: String, extra: String = "", image: String = "a.png") =
        """{"assets": {"medium": "$image"}, "mappingSize": {"width": 400, "height": 800}, $extra "items": [$items]}"""

    private val gba = """{"name": "Ours", "gameTypeIdentifier": "com.rileytestut.delta.game.gba", "representations": {
        "iphone": {"edgeToEdge": {"portrait": ${layout("""
            {"inputs": ["a"], "frame": {"x": 300, "y": 500, "width": 80, "height": 80}, "extendedEdges": {"right": 20}},
            {"inputs": ["a", "b"], "frame": {"x": 280, "y": 580, "width": 40, "height": 40}},
            {"inputs": ["fastForward"], "frame": {"x": 10, "y": 10, "width": 40, "height": 20}},
            {"inputs": ["toggleFastForward"], "frame": {"x": 60, "y": 10, "width": 40, "height": 20}},
            {"inputs": {"up": "up", "down": "down", "left": "left", "right": "right"}, "frame": {"x": 20, "y": 500, "width": 120, "height": 120}},
            {"inputs": {"up": "analogStickUp", "down": "analogStickDown", "left": "analogStickLeft", "right": "analogStickRight"},
             "frame": {"x": 20, "y": 650, "width": 100, "height": 100}, "thumbstick": {"name": "cap.png", "width": 40, "height": 40}},
            {"inputs": ["nothing"], "frame": {"x": 0, "y": 0, "width": 1, "height": 1}}
        """, """"gameScreenFrame": {"x": 20, "y": 40, "width": 360, "height": 240}, "extendedEdges": {"top": 5, "bottom": 5, "left": 5, "right": 5},""")}},
          "standard": {"landscape": ${layout("", image = "b.pdf")}}},
        "ipad": {"standard": {"portrait": ${layout("", image = "c.png")}}}
    }}"""

    @Test fun readsItsLayoutsAndItems() {
        val skin = DeltaSkin.load(skin(gba, "a.png", "b.pdf", "c.png", "cap.png"))!!
        assertEquals("Ours", skin.name)
        assertEquals(listOf(GameSystem.GameBoyAdvance), skin.systems)
        val upright = skin.layout(landscape = false, tablet = false)!!
        assertEquals("iphone.edgeToEdge.portrait", upright.key)
        assertEquals(SkinRect(20f, 40f, 360f, 240f), upright.screen)
        // An item nothing understands is left out.
        assertEquals(6, upright.items.size)
        val a = upright.items[0]
        assertEquals(DeltaTarget.Buttons(Pad.A), a.target)
        // The layout's edges, with the item's own right edge in place of the layout's.
        assertEquals(SkinRect(295f, 495f, 105f, 90f), a.hit)
        assertEquals(DeltaTarget.Buttons(Pad.A or Pad.B), upright.items[1].target)
        assertEquals(DeltaTarget.Action(DeltaAction.FastForward), upright.items[2].target)
        assertEquals(DeltaTarget.Action(DeltaAction.ToggleFastForward), upright.items[3].target)
        assertEquals(DeltaTarget.Dpad, upright.items[4].target)
        assertEquals(DeltaTarget.Stick(0), upright.items[5].target)
        assertEquals(40f, upright.items[5].thumb!!.w)
        assertTrue(!upright.hasMenu)
    }

    @Test fun picksTheLayoutAsTheIphoneDoes() {
        val skin = DeltaSkin.load(skin(gba, "a.png", "b.pdf", "c.png"))!!
        // A tablet takes the iPad's; a phone the iPhone's, edge-to-edge first; sideways, the only one there is.
        assertEquals("ipad.standard.portrait", skin.layout(landscape = false, tablet = true)!!.key)
        assertEquals("iphone.edgeToEdge.portrait", skin.layout(landscape = false, tablet = false)!!.key)
        assertEquals("iphone.standard.landscape", skin.layout(landscape = true, tablet = true)!!.key)
    }

    @Test fun noLayoutForAnOrientationMeansNone() {
        val upright = """{"name": "Up", "gameTypeIdentifier": "com.rileytestut.delta.game.nes", "representations": {
            "iphone": {"standard": {"portrait": ${layout("")}}}}}"""
        val skin = DeltaSkin.load(skin(upright, "a.png"))!!
        assertNull(skin.layout(landscape = true, tablet = false))
        assertNotNull(skin.preview(landscape = true))
    }

    @Test fun theDsScreensAreReadApart() {
        val ds = """{"name": "Two", "gameTypeIdentifier": "com.rileytestut.delta.game.ds", "representations": {"iphone": {"edgeToEdge": {"portrait":
            ${layout("", """"screens": [{"inputFrame": {"x": 0, "y": 0, "width": 256, "height": 192}, "outputFrame": {"x": 0, "y": 0, "width": 400, "height": 300}},
                {"inputFrame": {"x": 0, "y": 192, "width": 256, "height": 192}, "outputFrame": {"x": 0, "y": 300, "width": 400, "height": 300}},
                {"inputFrame": {"x": 0, "y": 100, "width": 256, "height": 192}, "outputFrame": {"x": 0, "y": 0, "width": 1, "height": 1}}],""")}}}}}"""
        val layout = DeltaSkin.load(skin(ds, "a.png"))!!.layout(false, false)!!
        // The third straddles both screens, so it is left out.
        assertEquals(2, layout.dsScreens.size)
        assertTrue(layout.dsScreens[1].touch)
        assertEquals(SkinRect(0f, 0.5f, 1f, 0.5f), layout.dsScreens[1].crop)
        // Without a gameScreenFrame, the first screen's place.
        assertEquals(SkinRect(0f, 0f, 400f, 300f), layout.screen)
    }

    @Test fun consolesMapTheirOwnButtons() {
        assertEquals(Pad.B, DeltaSkin.button("a", GameSystem.N64))
        assertEquals(Pad.A, DeltaSkin.button("c", GameSystem.Genesis))
        assertEquals(Pad.B, DeltaSkin.button("cross", GameSystem.Ps1))
        assertEquals(listOf(GameSystem.GameBoyColor, GameSystem.GameBoy), DeltaSkin.systems("com.rileytestut.delta.game.gbc"))
        assertEquals(emptyList<GameSystem>(), DeltaSkin.systems("com.example.game.unknown"))
    }

    @Test fun picturesOutsideTheSkinAndBrokenFilesAreRefused() {
        val outside = """{"name": "Out", "gameTypeIdentifier": "gba", "representations": {"iphone": {"standard": {"portrait": ${layout("", image = "../x.png")}}}}}"""
        val folder = skin(outside)
        File(folder.parentFile, "x.png").writeBytes(byteArrayOf(1))
        assertNull(DeltaSkin.load(folder))
        assertNull(DeltaSkin.load(skin("not json")))
        assertNull(DeltaSkin.load(skin("""{"name": "No layouts", "gameTypeIdentifier": "gba", "representations": {}}""")))
    }
}
