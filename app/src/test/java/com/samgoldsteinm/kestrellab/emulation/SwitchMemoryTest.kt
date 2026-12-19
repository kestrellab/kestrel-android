package com.samgoldsteinm.kestrellab.emulation

import com.samgoldsteinm.kestrellab.library.GameSystem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchMemoryTest {
    private val begin = "EDEN_NX2_TC_EXPECTED_MIB"
    private val hard = "EDEN_NX2_TC_CRITICAL_MIB"

    @Test fun smallerDevicesLetGoOfTexturesSooner() {
        assertEquals(mapOf(begin to "1024", hard to "1536"), SwitchMemory.limits(GameSystem.Switch2, 7573))
        assertEquals(mapOf(begin to "1792", hard to "2560"), SwitchMemory.limits(GameSystem.Switch2, 11_300))
        // Cleared, so one game's never stay for the next.
        assertEquals(mapOf(begin to null, hard to null), SwitchMemory.limits(GameSystem.Switch2, 15_200))
        assertEquals(mapOf(begin to "1536", hard to "2304"), SwitchMemory.limits(GameSystem.Switch, 7573))
        assertEquals(mapOf(begin to null, hard to null), SwitchMemory.limits(GameSystem.Switch, 11_300))
        assertEquals(mapOf(begin to null, hard to null), SwitchMemory.limits(GameSystem.Nes, 7573))
        // Eglantine wants 512 MB between the two.
        for (total in listOf(5500L, 7573L, 11_300L)) SwitchMemory.limits(GameSystem.Switch2, total).let { assertTrue(it[hard]!!.toInt() - it[begin]!!.toInt() >= 512) }
    }

    @Test fun whatTheAppHoldsIsRead() {
        val status = "Name:\tkestrel\nVmRSS:\t 5242880 kB\nRssAnon:\t 2097152 kB\nRssFile:\t  102400 kB\nRssShmem:\t 3043328 kB\nVmSwap:\t  512000 kB\n"
        assertEquals("the app holds 5120 MB (own 2048, the game's 2972, files 100), 500 MB packed away", SwitchMemory.held(status))
        assertEquals("the app holds 0 MB (own 0, the game's 0, files 0), 0 MB packed away", SwitchMemory.held(""))
    }

    @Test fun theLogKeepsWhatMatters() {
        val pipeline = "[ 1.0] Render.Vulkan <Info> vk_pipeline_cache.cpp:719:CreateGraphicsPipeline: 0x034b03f049193de6"
        assertEquals(listOf("driver", "lost"), SwitchMemory.brief("driver\n$pipeline\n", "$pipeline\nlost\n"))
        val long = SwitchMemory.brief((1..400).joinToString("\n") { "a$it" }, (1..900).joinToString("\n") { "b$it" })
        assertEquals(501, long.size)
        assertEquals("a1", long.first())
        assertEquals("b900", long.last())
    }

    @Test fun nothingLikeAKeyIsShared() {
        assertEquals("header_key = …", SwitchMemory.withoutKeys("header_key = 00112233445566778899aabbccddeeff"))
        assertEquals("title 0100000000010000 mounted", SwitchMemory.withoutKeys("title 0100000000010000 mounted"))
    }
}
