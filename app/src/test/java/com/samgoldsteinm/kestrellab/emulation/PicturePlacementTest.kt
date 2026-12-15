package com.samgoldsteinm.kestrellab.emulation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PicturePlacementTest {
    @Test fun theZoomAndTheMoveStayInReach() {
        val far = PicturePlacement(5f, -5f, 10f).clamped()
        assertEquals(3f, far.zoom)
        assertEquals(1.9f, far.x, 1e-5f)
        assertEquals(-1.9f, far.y, 1e-5f)
        assertEquals(0.5f, PicturePlacement(zoom = 0.1f).clamped().zoom)
    }

    @Test fun itSettlesOnCentredAndTheUsualSize() {
        val near = PicturePlacement(0.01f, -0.01f, 1.03f).snapped(null)
        assertTrue(near.isIdentity)
        val moved = PicturePlacement(0.2f, 0f, 1.2f).snapped(1.5f)
        assertEquals(PicturePlacement(0.2f, 0f, 1.2f), moved)
        assertEquals(1.5f, PicturePlacement(0f, 0f, 1.47f).snapped(1.5f).zoom)
    }

    @Test fun itIsKeptAsText() {
        val made = PicturePlacement(0.25f, -0.1f, 1.5f)
        assertEquals(made, PicturePlacement.read(made.write()))
        // The usual placement isn't kept at all.
        assertNull(PicturePlacement.read(PicturePlacement.IDENTITY.write()))
        assertNull(PicturePlacement.read("nonsense"))
    }

    @Test fun fillingTheSpace() {
        // A 4:3 picture in a 16:9 space fills it at 4/3 its size.
        assertEquals(4f / 3, PicturePlacement.fillZoom(4f / 3, 1600f, 900f)!!, 1e-4f)
        assertNull(PicturePlacement.fillZoom(0f, 100f, 100f))
    }
}
