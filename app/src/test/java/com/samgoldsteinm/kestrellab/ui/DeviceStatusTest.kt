package com.samgoldsteinm.kestrellab.ui

import android.os.BatteryManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceStatusTest {
    @Test fun aCableWinsOverWifiAndWifiOverMobileData() {
        assertEquals(Link.Wired, Link.of(wifi = true, mobile = true, wired = true))
        assertEquals(Link.Wifi, Link.of(wifi = true, mobile = true, wired = false))
        assertEquals(Link.Mobile, Link.of(wifi = false, mobile = true, wired = false))
        assertEquals(Link.Offline, Link.of(wifi = false, mobile = false, wired = false))
    }

    @Test fun theBatteryIsAPercentOfItsScale() {
        val half = Battery.of(50, 100, BatteryManager.BATTERY_STATUS_DISCHARGING, true)!!
        assertEquals(50, half.percent)
        assertFalse(half.charging)
        assertEquals(67, Battery.of(2, 3, BatteryManager.BATTERY_STATUS_CHARGING, true)!!.percent)
        assertTrue(Battery.of(100, 100, BatteryManager.BATTERY_STATUS_FULL, true)!!.charging)
    }

    @Test fun noBatteryShowsNone() {
        assertNull(Battery.of(-1, 100, 0, true))
        assertNull(Battery.of(50, 100, 0, false))
        assertNull(Battery.of(50, 0, 0, true))
    }

    @Test fun itFillsInFifthsAndIsLowAtFifteenUnlessCharging() {
        assertEquals(1f, Battery(97, false).fill)
        assertEquals(0.6f, Battery(52, false).fill)
        assertEquals(0.1f, Battery(4, false).fill)
        assertEquals(0f, Battery(0, false).fill)
        assertTrue(Battery(15, false).low)
        assertFalse(Battery(15, true).low)
        assertFalse(Battery(16, false).low)
    }
}
