package com.musicintime.workout

import com.musicintime.service.HeadsetBattery
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadsetBatteryTest {
    @Test
    fun lowBelow30_blinks() {
        assertTrue(HeadsetBattery.Info("Buds", 29).low)
        assertTrue(HeadsetBattery.Info("Buds", 0).low)
        assertFalse(HeadsetBattery.Info("Buds", 30).low)
        assertFalse(HeadsetBattery.Info("Buds", 100).low)
        assertFalse("unknown is not low", HeadsetBattery.isLow(-1))
    }

    @Test
    fun onlyHeadphonesCount_notCarOrSpeaker() {
        assertTrue(HeadsetBattery.isHeadsetClass(0x0404)) // wearable headset (earbuds)
        assertTrue(HeadsetBattery.isHeadsetClass(0x0418)) // headphones
        assertFalse(HeadsetBattery.isHeadsetClass(0x0420)) // car audio
        assertFalse(HeadsetBattery.isHeadsetClass(0x0408)) // hands-free (car kits)
        assertFalse(HeadsetBattery.isHeadsetClass(0x0414)) // loudspeaker
        assertFalse(HeadsetBattery.isHeadsetClass(0x041C)) // portable audio
    }
}
