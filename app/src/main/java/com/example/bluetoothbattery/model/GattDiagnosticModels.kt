package com.example.bluetoothbattery.model

import android.bluetooth.BluetoothGattCharacteristic
import java.util.Locale
import java.util.UUID

data class GattCharacteristicInfo(
    val uuid: String,
    val name: String?,
    val properties: Int,
    val rawBytes: ByteArray? = null,
    val readError: String? = null
) {
    val isReadable: Boolean
        get() = (properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0

    val propertyLabels: List<String>
        get() = buildList {
            if ((properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0) add("READ")
            if ((properties and BluetoothGattCharacteristic.PROPERTY_WRITE) != 0) add("WRITE")
            if ((properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) add("WRITE_NR")
            if ((properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0) add("NOTIFY")
            if ((properties and BluetoothGattCharacteristic.PROPERTY_INDICATE) != 0) add("INDICATE")
        }

    val hexValue: String?
        get() = rawBytes?.takeIf { it.isNotEmpty() }?.let { GattFormatters.toHex(it) }

    val decimalValue: String?
        get() = rawBytes?.takeIf { it.isNotEmpty() }?.let { GattFormatters.toDecimals(it) }

    val utf8Preview: String?
        get() = rawBytes?.let { GattFormatters.toPrintableText(it) }
}

data class GattServiceInfo(
    val uuid: String,
    val name: String?,
    val isPrimary: Boolean,
    val characteristics: List<GattCharacteristicInfo>
) {
    val isStandardSig: Boolean
        get() = KnownGattUuids.extractShortUuid16(uuid) != null
}

data class GattInspectionResult(
    val deviceName: String,
    val deviceAddress: String,
    val connected: Boolean,
    val statusMessage: String,
    val services: List<GattServiceInfo>,
    val elapsedMs: Long
) {
    val totalCharacteristics: Int
        get() = services.sumOf { it.characteristics.size }

    val hasBatteryService: Boolean
        get() = services.any { KnownGattUuids.extractShortUuid16(it.uuid) == "180F" }

    val vendorServiceCount: Int
        get() = services.count { !it.isStandardSig }
}

object GattFormatters {
    fun toHex(bytes: ByteArray): String {
        return bytes.joinToString(" ") { b ->
            String.format(Locale.US, "%02X", b.toInt() and 0xFF)
        }
    }

    fun toDecimals(bytes: ByteArray): String {
        return bytes.joinToString(", ") { b ->
            (b.toInt() and 0xFF).toString()
        }
    }

    /**
     * Returns a clean UTF-8 string preview only if all bytes are printable ASCII/UTF-8 text
     * (with optional trailing NUL bytes stripped).
     */
    fun toPrintableText(bytes: ByteArray): String? {
        val trimmed = bytes.dropLastWhile { it == 0.toByte() }.toByteArray()
        if (trimmed.isEmpty()) return null
        val printable = trimmed.all { b ->
            val v = b.toInt() and 0xFF
            v in 0x20..0x7E || v == 0x09 || v == 0x0A || v == 0x0D
        }
        if (!printable) return null
        return String(trimmed, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
    }

    fun buildTextReport(result: GattInspectionResult): String = buildString {
        appendLine("=== BLE GATT 诊断报告 ===")
        appendLine("设备名称: ${result.deviceName}")
        appendLine("MAC 地址: ${result.deviceAddress}")
        appendLine("连接结果: ${if (result.connected) "成功" else "失败"} (${result.statusMessage})")
        appendLine("耗时: ${result.elapsedMs} ms")
        appendLine("服务数: ${result.services.size} | 特征值数: ${result.totalCharacteristics}")
        appendLine("标准电池服务(0x180F): ${if (result.hasBatteryService) "有" else "无"}")
        appendLine()
        result.services.forEachIndexed { index, service ->
            val label = service.name ?: "厂商自定义服务"
            appendLine("[${index + 1}] $label (${service.uuid})")
            service.characteristics.forEach { ch ->
                val chLabel = ch.name ?: "自定义特征"
                val props = ch.propertyLabels.joinToString("/").ifEmpty { "NONE" }
                appendLine("  - $chLabel (${ch.uuid}) [$props]")
                if (ch.rawBytes != null) {
                    if (ch.rawBytes.isEmpty()) {
                        appendLine("      值: (空)")
                    } else {
                        appendLine("      HEX: ${ch.hexValue} | DEC: [${ch.decimalValue}]")
                        ch.utf8Preview?.let { appendLine("      TXT: \"$it\"") }
                    }
                } else if (ch.readError != null) {
                    appendLine("      读取: ${ch.readError}")
                }
            }
        }
    }
}

object KnownGattUuids {
    private const val BASE_SIG_SUFFIX = "-0000-1000-8000-00805f9b34fb"

    private val standardServices = mapOf(
        "1800" to "Generic Access (通用访问)",
        "1801" to "Generic Attribute (通用属性)",
        "180A" to "Device Information (设备信息)",
        "180F" to "Battery Service (标准电池服务)",
        "1812" to "Human Interface Device (HID 键鼠)",
        "1813" to "Scan Parameters (扫描参数)",
        "1804" to "Tx Power (发射功率)",
        "1802" to "Immediate Alert",
        "1803" to "Link Loss",
        "1805" to "Current Time",
        "180D" to "Heart Rate (心率)",
        "FE59" to "Nordic DFU (固件升级)",
        "FE2C" to "Google Fast Pair",
        "FD6F" to "Exposure Notification"
    )

    private val vendorServices = mapOf(
        "00010000-0000-1000-8000-011f2000046d" to "Logitech HID++ (罗技私有服务)",
        "6e400001-b5a3-f393-e0a9-e50e24dcca9e" to "Nordic UART Service (NUS)",
        "0000fee0-0000-1000-8000-00805f9b34fb" to "Xiaomi / Huami Wearable",
        "0000fdce-0000-1000-8000-00805f9b34fb" to "Vendor Custom Service"
    )

    private val standardCharacteristics = mapOf(
        "2A00" to "Device Name (设备名称)",
        "2A01" to "Appearance (外观类型)",
        "2A04" to "Peripheral Preferred Connection Params",
        "2A05" to "Service Changed",
        "2A19" to "Battery Level (电池电量 %)",
        "2A1A" to "Battery Power State",
        "2A1B" to "Battery Level State",
        "2A23" to "System ID",
        "2A24" to "Model Number (型号)",
        "2A25" to "Serial Number (序列号)",
        "2A26" to "Firmware Revision (固件版本)",
        "2A27" to "Hardware Revision (硬件版本)",
        "2A28" to "Software Revision (软件版本)",
        "2A29" to "Manufacturer Name (厂商名称)",
        "2A50" to "PnP ID (厂商/产品ID)",
        "2A4A" to "HID Information",
        "2A4B" to "HID Report Map",
        "2A4C" to "HID Control Point",
        "2A4D" to "HID Report",
        "2A4E" to "Protocol Mode",
        "2A33" to "Boot Mouse Input Report",
        "2A22" to "Boot Keyboard Input Report"
    )

    private val vendorCharacteristics = mapOf(
        "00010001-0000-1000-8000-011f2000046d" to "Logitech HID++ Channel"
    )

    fun extractShortUuid16(uuid: String): String? {
        val lower = uuid.lowercase(Locale.US)
        if (lower.endsWith(BASE_SIG_SUFFIX) && lower.startsWith("0000") && lower.length == 36) {
            return lower.substring(4, 8).uppercase(Locale.US)
        }
        return null
    }

    fun serviceName(uuid: UUID): String? = serviceName(uuid.toString())

    fun serviceName(uuid: String): String? {
        val lower = uuid.lowercase(Locale.US)
        vendorServices[lower]?.let { return it }
        val short16 = extractShortUuid16(lower) ?: return null
        return standardServices[short16]
    }

    fun characteristicName(uuid: UUID): String? = characteristicName(uuid.toString())

    fun characteristicName(uuid: String): String? {
        val lower = uuid.lowercase(Locale.US)
        vendorCharacteristics[lower]?.let { return it }
        val short16 = extractShortUuid16(lower) ?: return null
        return standardCharacteristics[short16]
    }
}
