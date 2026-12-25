package com.example.bluetoothbattery.model

import android.bluetooth.BluetoothClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BatteryUtilsTest {

    @Test
    fun parseBleBatteryBytes_validRange() {
        assertEquals(0, BatteryUtils.parseBleBatteryBytes(byteArrayOf(0)))
        assertEquals(78, BatteryUtils.parseBleBatteryBytes(byteArrayOf(78)))
        assertEquals(100, BatteryUtils.parseBleBatteryBytes(byteArrayOf(100)))
    }

    @Test
    fun parseBleBatteryBytes_invalidOrEmptyReturnsNull() {
        assertNull(BatteryUtils.parseBleBatteryBytes(null))
        assertNull(BatteryUtils.parseBleBatteryBytes(byteArrayOf()))
        assertNull(BatteryUtils.parseBleBatteryBytes(byteArrayOf(101)))
        assertNull(BatteryUtils.parseBleBatteryBytes(byteArrayOf(0xFF.toByte())))
    }

    @Test
    fun normalizeSystemBatteryLevel_handlesBounds() {
        assertNull(BatteryUtils.normalizeSystemBatteryLevel(null))
        assertNull(BatteryUtils.normalizeSystemBatteryLevel(-1))
        assertNull(BatteryUtils.normalizeSystemBatteryLevel(105))
        assertEquals(0, BatteryUtils.normalizeSystemBatteryLevel(0))
        assertEquals(65, BatteryUtils.normalizeSystemBatteryLevel(65))
        assertEquals(100, BatteryUtils.normalizeSystemBatteryLevel(100))
    }

    @Test
    fun sortDevices_placesConnectedAndLowBatteryFirst() {
        val devices = listOf(
            BluetoothDeviceBattery(
                address = "00:00:00:00:00:01",
                name = "Offline Speaker",
                category = DeviceCategory.AUDIO,
                isConnected = false,
                batteryLevel = 90,
                batterySource = BatterySource.SYSTEM
            ),
            BluetoothDeviceBattery(
                address = "00:00:00:00:00:02",
                name = "Headphones High",
                category = DeviceCategory.AUDIO,
                isConnected = true,
                batteryLevel = 80,
                batterySource = BatterySource.SYSTEM
            ),
            BluetoothDeviceBattery(
                address = "00:00:00:00:00:03",
                name = "Mouse Low",
                category = DeviceCategory.PERIPHERAL,
                isConnected = true,
                batteryLevel = 15,
                batterySource = BatterySource.BLE_GATT
            ),
            BluetoothDeviceBattery(
                address = "00:00:00:00:00:04",
                name = "Keyboard Unknown",
                category = DeviceCategory.PERIPHERAL,
                isConnected = true,
                batteryLevel = null,
                batterySource = BatterySource.UNKNOWN
            )
        )

        val sorted = BatteryUtils.sortDevices(devices)
        assertEquals(
            listOf("Mouse Low", "Headphones High", "Keyboard Unknown", "Offline Speaker"),
            sorted.map { it.name }
        )
        assertTrue(sorted[0].isLowBattery)
        assertFalse(sorted[1].isLowBattery)
    }

    @Test
    fun deviceCategory_mapsMajorClasses() {
        assertEquals(
            DeviceCategory.AUDIO,
            DeviceCategory.fromMajorDeviceClass(BluetoothClass.Device.Major.AUDIO_VIDEO)
        )
        assertEquals(
            DeviceCategory.PERIPHERAL,
            DeviceCategory.fromMajorDeviceClass(BluetoothClass.Device.Major.PERIPHERAL)
        )
        assertEquals(
            DeviceCategory.WEARABLE,
            DeviceCategory.fromMajorDeviceClass(BluetoothClass.Device.Major.WEARABLE)
        )
        assertEquals(DeviceCategory.OTHER, DeviceCategory.fromMajorDeviceClass(null))
    }
}
