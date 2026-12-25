package com.example.bluetoothbattery.model

import android.bluetooth.BluetoothClass

enum class DeviceCategory(val label: String) {
    AUDIO("音频设备"),
    PERIPHERAL("键鼠外设"),
    WEARABLE("穿戴设备"),
    PHONE("手机"),
    COMPUTER("电脑"),
    OTHER("蓝牙设备");

    companion object {
        fun fromMajorDeviceClass(majorClass: Int?): DeviceCategory {
            return when (majorClass) {
                BluetoothClass.Device.Major.AUDIO_VIDEO -> AUDIO
                BluetoothClass.Device.Major.PERIPHERAL -> PERIPHERAL
                BluetoothClass.Device.Major.WEARABLE -> WEARABLE
                BluetoothClass.Device.Major.PHONE -> PHONE
                BluetoothClass.Device.Major.COMPUTER -> COMPUTER
                else -> OTHER
            }
        }
    }
}

enum class BatterySource(val label: String) {
    SYSTEM("系统蓝牙协议"),
    BROADCAST("系统实时广播"),
    BLE_GATT("BLE 电池服务"),
    UNKNOWN("未上报电量")
}

data class BluetoothDeviceBattery(
    val address: String,
    val name: String,
    val category: DeviceCategory,
    val isConnected: Boolean,
    val batteryLevel: Int?, // 0..100 or null when unavailable
    val batterySource: BatterySource,
    val isProbingBle: Boolean = false,
    val lastUpdatedMillis: Long = System.currentTimeMillis()
) {
    val isLowBattery: Boolean
        get() = batteryLevel != null && batteryLevel in 0..20
}

object BatteryUtils {
    /**
     * Parses a raw BLE Battery Level characteristic payload (0x2A19) into 0..100,
     * or null if invalid.
     */
    fun parseBleBatteryBytes(bytes: ByteArray?): Int? {
        if (bytes == null || bytes.isEmpty()) return null
        val level = bytes[0].toInt() and 0xFF
        return level.takeIf { it in 0..100 }
    }

    /**
     * Normalizes a system battery integer (e.g. from BluetoothDevice.getBatteryLevel or broadcast)
     * into 0..100, or null if unknown (-1 or out of range).
     */
    fun normalizeSystemBatteryLevel(raw: Int?): Int? {
        return raw?.takeIf { it in 0..100 }
    }

    /**
     * Sorts devices: connected first, then known battery ascending (low battery surfaces first),
     * then alphabetically by name.
     */
    fun sortDevices(devices: List<BluetoothDeviceBattery>): List<BluetoothDeviceBattery> {
        return devices.sortedWith(
            compareByDescending<BluetoothDeviceBattery> { it.isConnected }
                .thenBy { it.batteryLevel == null }
                .thenBy { it.batteryLevel ?: Int.MAX_VALUE }
                .thenBy { it.name.lowercase() }
        )
    }
}
