package com.example.bluetoothbattery.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MouseLagModelsTest {

    @Test
    fun classifyWifiFrequency_distinguishes24And5Ghz() {
        assertEquals(WifiBand.GHZ_2_4, MouseLagAnalyzer.classifyWifiFrequency(2437))
        assertEquals(WifiBand.GHZ_5, MouseLagAnalyzer.classifyWifiFrequency(5180))
        assertEquals(WifiBand.GHZ_6, MouseLagAnalyzer.classifyWifiFrequency(6115))
        assertEquals(WifiBand.UNKNOWN, MouseLagAnalyzer.classifyWifiFrequency(null))
        assertEquals(WifiBand.UNKNOWN, MouseLagAnalyzer.classifyWifiFrequency(-1))
    }

    @Test
    fun computeMetrics_calculatesPollingRateAndStutters() {
        val deltas = List(18) { 8L } + listOf(40L, 120L)
        val metrics = MouseLagAnalyzer.computeMetrics(
            deltasMs = deltas,
            batchedEventCount = 2,
            mouseEventCount = 20
        )

        assertEquals(20, metrics.sampleCount)
        assertEquals(120L, metrics.maxDeltaMs)
        assertEquals(1, metrics.mildStutterCount)
        assertEquals(1, metrics.severeStutterCount)
        assertTrue(metrics.pollingRateHz in 60.0..70.0)
    }

    @Test
    fun buildDiagnosis_flagsWifi24AndHighRttAndStutters() {
        val metrics = MouseLagAnalyzer.computeMetrics(
            deltasMs = List(20) { 10L } + listOf(150L),
            batchedEventCount = 0,
            mouseEventCount = 21
        )
        val bleSamples = listOf(
            BleLinkSample(1000L, -84, 210L, true, "采样正常"),
            BleLinkSample(1500L, -82, 190L, true, "采样正常")
        )

        val diagnosis = MouseLagAnalyzer.buildDiagnosis(
            metrics = metrics,
            bleSamples = bleSamples,
            wifiBand = WifiBand.GHZ_2_4,
            hasConnectedBtAudio = true
        )

        assertTrue(diagnosis.any { it.isWarning && it.title.contains("2.4 GHz") })
        assertTrue(diagnosis.any { it.isWarning && it.title.contains("蓝牙音频") })
        assertTrue(diagnosis.any { it.isWarning && it.title.contains("信号偏弱") })
        assertTrue(diagnosis.any { it.isWarning && it.title.contains("往返延迟偏高") })
        assertTrue(diagnosis.any { it.isWarning && it.title.contains("明显卡顿") })

        val report = MouseLagAnalyzer.buildTextReport(
            deviceName = "JZ M3",
            deviceAddress = "D1:01:07:40:05:3E",
            metrics = metrics,
            bleSamples = bleSamples,
            wifiBand = WifiBand.GHZ_2_4,
            wifiFrequencyMhz = 2437,
            hasConnectedBtAudio = true,
            diagnosis = diagnosis
        )
        assertTrue(report.contains("JZ M3"))
        assertTrue(report.contains("2437 MHz"))
        assertTrue(report.contains("严重卡顿(>=80ms): 1 次"))
    }
}
