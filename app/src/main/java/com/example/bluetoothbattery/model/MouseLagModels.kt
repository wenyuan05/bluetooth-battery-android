package com.example.bluetoothbattery.model

import kotlin.math.roundToInt

data class BleLinkSample(
    val timestampMillis: Long,
    val rssiDbm: Int?,
    val rttMs: Long?,
    val isConnected: Boolean,
    val statusText: String
)

enum class WifiBand(val label: String) {
    GHZ_2_4("2.4 GHz（易与蓝牙同频干扰）"),
    GHZ_5("5 GHz（无同频干扰）"),
    GHZ_6("6 GHz（无同频干扰）"),
    UNKNOWN("未获取到频段")
}

data class MouseLagMetrics(
    val sampleCount: Int = 0,
    val recentDeltasMs: List<Long> = emptyList(),
    val pollingRateHz: Double = 0.0,
    val avgDeltaMs: Double = 0.0,
    val p95DeltaMs: Long = 0L,
    val maxDeltaMs: Long = 0L,
    val mildStutterCount: Int = 0,   // 25..79 ms
    val severeStutterCount: Int = 0, // >= 80 ms
    val batchedEventCount: Int = 0,  // events with historical samples > 0
    val mouseEventCount: Int = 0
)

data class DiagnosisItem(
    val title: String,
    val detail: String,
    val isWarning: Boolean
)

object MouseLagAnalyzer {
    const val MILD_STUTTER_THRESHOLD_MS = 25L
    const val SEVERE_STUTTER_THRESHOLD_MS = 80L
    // Ignore pauses longer than 1.5s (user stopped moving the mouse intentionally)
    const val IDLE_GAP_CUTOFF_MS = 1_500L
    const val MAX_HISTORY_SAMPLES = 100

    fun classifyWifiFrequency(frequencyMhz: Int?): WifiBand {
        if (frequencyMhz == null || frequencyMhz <= 0) return WifiBand.UNKNOWN
        return when (frequencyMhz) {
            in 2400..2500 -> WifiBand.GHZ_2_4
            in 4900..5900 -> WifiBand.GHZ_5
            in 5925..7125 -> WifiBand.GHZ_6
            else -> WifiBand.UNKNOWN
        }
    }

    fun classifyRssiLabel(rssiDbm: Int?): String {
        if (rssiDbm == null) return "未采样"
        return when {
            rssiDbm >= -60 -> "信号极佳 ($rssiDbm dBm)"
            rssiDbm >= -75 -> "信号良好 ($rssiDbm dBm)"
            rssiDbm >= -85 -> "信号较弱 ($rssiDbm dBm)"
            else -> "信号差 ($rssiDbm dBm)"
        }
    }

    fun computeMetrics(
        deltasMs: List<Long>,
        batchedEventCount: Int,
        mouseEventCount: Int
    ): MouseLagMetrics {
        if (deltasMs.isEmpty()) {
            return MouseLagMetrics(
                batchedEventCount = batchedEventCount,
                mouseEventCount = mouseEventCount
            )
        }
        val avg = deltasMs.average()
        val sorted = deltasMs.sorted()
        val p95Index = ((sorted.size - 1) * 0.95).roundToInt().coerceIn(0, sorted.lastIndex)
        val p95 = sorted[p95Index]
        val max = sorted.last()
        val hz = if (avg > 0.0) 1000.0 / avg else 0.0
        val mild = deltasMs.count { it in MILD_STUTTER_THRESHOLD_MS until SEVERE_STUTTER_THRESHOLD_MS }
        val severe = deltasMs.count { it >= SEVERE_STUTTER_THRESHOLD_MS }

        return MouseLagMetrics(
            sampleCount = deltasMs.size,
            recentDeltasMs = deltasMs.takeLast(MAX_HISTORY_SAMPLES),
            pollingRateHz = hz,
            avgDeltaMs = avg,
            p95DeltaMs = p95,
            maxDeltaMs = max,
            mildStutterCount = mild,
            severeStutterCount = severe,
            batchedEventCount = batchedEventCount,
            mouseEventCount = mouseEventCount
        )
    }

    fun buildDiagnosis(
        metrics: MouseLagMetrics,
        bleSamples: List<BleLinkSample>,
        wifiBand: WifiBand,
        hasConnectedBtAudio: Boolean
    ): List<DiagnosisItem> {
        val items = mutableListOf<DiagnosisItem>()

        if (wifiBand == WifiBand.GHZ_2_4) {
            items.add(
                DiagnosisItem(
                    title = "检测到 2.4 GHz Wi-Fi 同频干扰风险",
                    detail = "平板蓝牙与 2.4 GHz Wi-Fi 共享同一频段/天线，极易导致蓝牙鼠标丢包和延迟。建议优先切换至 5 GHz Wi-Fi。",
                    isWarning = true
                )
            )
        } else if (wifiBand == WifiBand.GHZ_5 || wifiBand == WifiBand.GHZ_6) {
            items.add(
                DiagnosisItem(
                    title = "Wi-Fi 频段正常（${wifiBand.name.replace("GHZ_", "")} GHz）",
                    detail = "当前 Wi-Fi 未与 2.4 GHz 蓝牙同频冲突。",
                    isWarning = false
                )
            )
        }

        if (hasConnectedBtAudio) {
            items.add(
                DiagnosisItem(
                    title = "同时连接了蓝牙音频设备",
                    detail = "蓝牙耳机/音箱会占用大量蓝牙射频时隙，与低功耗鼠标并发时容易出现明显卡顿。可尝试先断开蓝牙音频对比测试。",
                    isWarning = true
                )
            )
        }

        val validRssi = bleSamples.mapNotNull { it.rssiDbm }
        val validRtt = bleSamples.mapNotNull { it.rttMs }
        if (validRssi.isNotEmpty()) {
            val avgRssi = validRssi.average().roundToInt()
            if (avgRssi < -78) {
                items.add(
                    DiagnosisItem(
                        title = "BLE 信号偏弱（平均 $avgRssi dBm）",
                        detail = "鼠标与平板间信号衰减明显，建议远离金属桌面/USB 3.0 扩展坞并缩短距离。",
                        isWarning = true
                    )
                )
            }
        }
        if (validRtt.isNotEmpty()) {
            val maxRtt = validRtt.max()
            val avgRtt = validRtt.average().roundToInt()
            if (maxRtt >= 180 || avgRtt >= 80) {
                items.add(
                    DiagnosisItem(
                        title = "BLE 链路往返延迟偏高（平均 ${avgRtt}ms / 峰值 ${maxRtt}ms）",
                        detail = "无线链路存在明显排队或重传，通常由 2.4GHz 干扰、平板省电策略或鼠标休眠唤醒延迟导致。",
                        isWarning = true
                    )
                )
            } else {
                items.add(
                    DiagnosisItem(
                        title = "BLE 链路延迟良好（平均 ${avgRtt}ms / 峰值 ${maxRtt}ms）",
                        detail = "底层蓝牙链路响应稳定。",
                        isWarning = false
                    )
                )
            }
        }

        if (metrics.sampleCount >= 20) {
            when {
                metrics.severeStutterCount > 0 -> {
                    items.add(
                        DiagnosisItem(
                            title = "检测到 ${metrics.severeStutterCount} 次明显卡顿（峰值 ${metrics.maxDeltaMs}ms）",
                            detail = "连续移动过程中出现超过 80ms 的输入中断，实测回报率约 ${metrics.pollingRateHz.roundToInt()} Hz（P95 间隔 ${metrics.p95DeltaMs}ms）。",
                            isWarning = true
                        )
                    )
                }

                metrics.pollingRateHz < 55.0 -> {
                    items.add(
                        DiagnosisItem(
                            title = "鼠标实测回报率偏低（${metrics.pollingRateHz.roundToInt()} Hz）",
                            detail = "BLE 鼠标流畅移动一般应达到 70–133 Hz，当前偏低可能是系统连接间隔被拉长或鼠标处于省电模式。",
                            isWarning = true
                        )
                    )
                }

                else -> {
                    items.add(
                        DiagnosisItem(
                            title = "当前滑动流畅（约 ${metrics.pollingRateHz.roundToInt()} Hz，最大间隔 ${metrics.maxDeltaMs}ms）",
                            detail = "未检测到明显输入卡顿。",
                            isWarning = false
                        )
                    )
                }
            }
        }

        if (items.isEmpty()) {
            items.add(
                DiagnosisItem(
                    title = "等待采样数据",
                    detail = "请在上方测试区内用蓝牙鼠标连续画圈移动 5–10 秒，并可同时开启 BLE 链路监测。",
                    isWarning = false
                )
            )
        }

        return items
    }

    fun buildTextReport(
        deviceName: String?,
        deviceAddress: String?,
        metrics: MouseLagMetrics,
        bleSamples: List<BleLinkSample>,
        wifiBand: WifiBand,
        wifiFrequencyMhz: Int?,
        hasConnectedBtAudio: Boolean,
        diagnosis: List<DiagnosisItem>
    ): String = buildString {
        appendLine("=== 蓝牙鼠标卡顿/延迟检测报告 ===")
        if (deviceName != null && deviceAddress != null) {
            appendLine("监测设备: $deviceName ($deviceAddress)")
        }
        appendLine("Wi-Fi 频段: ${wifiBand.label}${wifiFrequencyMhz?.let { " ($it MHz)" } ?: ""}")
        appendLine("蓝牙音频共存: ${if (hasConnectedBtAudio) "是（已连接音频设备）" else "否"}")
        appendLine()
        appendLine("[鼠标输入采样]")
        appendLine("有效间隔样本: ${metrics.sampleCount} (鼠标事件: ${metrics.mouseEventCount}, 批量打包: ${metrics.batchedEventCount})")
        appendLine("实测回报率: ${"%.1f".format(metrics.pollingRateHz)} Hz")
        appendLine("平均间隔: ${"%.1f".format(metrics.avgDeltaMs)} ms | P95: ${metrics.p95DeltaMs} ms | 最大卡顿: ${metrics.maxDeltaMs} ms")
        appendLine("轻度抖动(25-79ms): ${metrics.mildStutterCount} 次 | 严重卡顿(>=80ms): ${metrics.severeStutterCount} 次")

        val validRssi = bleSamples.mapNotNull { it.rssiDbm }
        val validRtt = bleSamples.mapNotNull { it.rttMs }
        if (bleSamples.isNotEmpty()) {
            appendLine()
            appendLine("[BLE 链路监测]")
            appendLine("采样次数: ${bleSamples.size}")
            if (validRssi.isNotEmpty()) {
                appendLine("RSSI: 平均 ${validRssi.average().roundToInt()} dBm (范围 ${validRssi.min()} ~ ${validRssi.max()} dBm)")
            }
            if (validRtt.isNotEmpty()) {
                appendLine("GATT RTT: 平均 ${validRtt.average().roundToInt()} ms | 峰值 ${validRtt.max()} ms | 最低 ${validRtt.min()} ms")
            }
        }

        appendLine()
        appendLine("[诊断结论]")
        diagnosis.forEach { item ->
            val mark = if (item.isWarning) "!" else "✓"
            appendLine("$mark ${item.title}: ${item.detail}")
        }
    }
}
