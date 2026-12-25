package com.example.bluetoothbattery.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GattDiagnosticModelsTest {

    @Test
    fun knownGattUuids_resolvesStandardAndVendorNames() {
        assertEquals("180F", KnownGattUuids.extractShortUuid16("0000180f-0000-1000-8000-00805f9b34fb"))
        assertNull(KnownGattUuids.extractShortUuid16("00010000-0000-1000-8000-011f2000046d"))

        assertTrue(
            KnownGattUuids.serviceName("0000180f-0000-1000-8000-00805f9b34fb")
                ?.contains("Battery Service") == true
        )
        assertTrue(
            KnownGattUuids.serviceName("00010000-0000-1000-8000-011f2000046d")
                ?.contains("Logitech HID++") == true
        )
        assertTrue(
            KnownGattUuids.characteristicName("00002a19-0000-1000-8000-00805f9b34fb")
                ?.contains("Battery Level") == true
        )
    }

    @Test
    fun formatters_renderHexDecimalsAndPrintableText() {
        assertEquals("00 5A FF", GattFormatters.toHex(byteArrayOf(0x00, 0x5A, 0xFF.toByte())))
        assertEquals("0, 90, 255", GattFormatters.toDecimals(byteArrayOf(0x00, 0x5A, 0xFF.toByte())))
        assertEquals("Logitech", GattFormatters.toPrintableText("Logitech\u0000".toByteArray()))
        assertNull(GattFormatters.toPrintableText(byteArrayOf(0x01, 0x02, 0xFE.toByte())))
    }

    @Test
    fun buildTextReport_includesServicesAndSummary() {
        val result = GattInspectionResult(
            deviceName = "My Mouse",
            deviceAddress = "AA:BB:CC:DD:EE:FF",
            connected = true,
            statusMessage = "扫描完成",
            elapsedMs = 420,
            services = listOf(
                GattServiceInfo(
                    uuid = "0000180a-0000-1000-8000-00805f9b34fb",
                    name = "Device Information (设备信息)",
                    isPrimary = true,
                    characteristics = listOf(
                        GattCharacteristicInfo(
                            uuid = "00002a29-0000-1000-8000-00805f9b34fb",
                            name = "Manufacturer Name (厂商名称)",
                            properties = 0x02, // READ
                            rawBytes = "Acme".toByteArray()
                        )
                    )
                )
            )
        )

        assertFalse(result.hasBatteryService)
        assertEquals(0, result.vendorServiceCount)

        val report = GattFormatters.buildTextReport(result)
        assertTrue(report.contains("My Mouse"))
        assertTrue(report.contains("标准电池服务(0x180F): 无"))
        assertTrue(report.contains("TXT: \"Acme\""))
    }
}
