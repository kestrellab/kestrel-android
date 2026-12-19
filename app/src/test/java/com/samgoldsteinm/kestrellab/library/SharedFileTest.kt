package com.samgoldsteinm.kestrellab.library

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SharedFileTest {
    private val kept = Game("a", "Kestrel Test", GameSystem.Nes, "file:///card/Games/Kestrel Test.nes", fileName = "Kestrel Test.nes", size = 4000)

    @Test fun aFileAnotherGameMayPlayFromIsFoundOut() {
        // The same file, seen through a folder the player added.
        val other = kept.copy(id = "b", title = "Kestrel Test 2", uri = "content://tree/card/Games/Kestrel%20Test.nes", fileName = "Games/Kestrel Test.nes")
        assertTrue(SameGame.fileInUse(kept, listOf(other)))
        assertFalse(SameGame.fileInUse(kept, listOf(kept)))
        assertFalse(SameGame.fileInUse(kept, listOf(other.copy(size = 5000), other.copy(fileName = "Another.nes"))))
        assertFalse(SameGame.fileInUse(kept, emptyList()))
    }
}
