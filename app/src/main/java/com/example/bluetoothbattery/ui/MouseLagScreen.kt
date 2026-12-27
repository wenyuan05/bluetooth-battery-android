package com.example.bluetoothbattery.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.bluetoothbattery.model.BluetoothDeviceBattery
import com.example.bluetoothbattery.model.DiagnosisItem
import com.example.bluetoothbattery.model.MouseLagAnalyzer
import com.example.bluetoothbattery.model.MouseLagMetrics
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MouseLagScreen(
    state: MouseLagUiState,
    availableDevices: List<BluetoothDeviceBattery>,
    onBack: () -> Unit,
    onSelectDevice: (BluetoothDeviceBattery) -> Unit,
    onPointerMove: (eventTimeMs: Long, isMouse: Boolean, historicalCount: Int) -> Unit,
    onResetMetrics: () -> Unit,
    onToggleBleMonitor: () -> Unit
) {
    BackHandler(onBack = onBack)

    val clipboardManager = LocalClipboardManager.current
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回"
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = "鼠标卡顿与延迟检测",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = state.selectedDeviceName?.let { "当前监测：$it" } ?: "实时回报率 · 链路 RTT · 干扰诊断",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(
                        onClick = {
                            val report = MouseLagAnalyzer.buildTextReport(
                                deviceName = state.selectedDeviceName,
                                deviceAddress = state.selectedDeviceAddress,
                                metrics = state.metrics,
                                bleSamples = state.bleSamples,
                                wifiBand = state.wifiBand,
                                wifiFrequencyMhz = state.wifiFrequencyMhz,
                                hasConnectedBtAudio = state.hasConnectedBtAudio,
                                diagnosis = state.diagnosis
                            )
                            clipboardManager.setText(AnnotatedString(report))
                            scope.launch {
                                snackbarHostState.showSnackbar("已复制卡顿检测报告到剪贴板")
                            }
                        }
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = "复制检测报告"
                        )
                    }
                    IconButton(onClick = onResetMetrics) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "重置统计"
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(key = "test-pad") {
                MouseTestPadCard(
                    metrics = state.metrics,
                    onPointerMove = onPointerMove,
                    onReset = onResetMetrics
                )
            }

            item(key = "ble-link") {
                BleLinkMonitorCard(
                    state = state,
                    availableDevices = availableDevices,
                    onSelectDevice = onSelectDevice,
                    onToggleBleMonitor = onToggleBleMonitor
                )
            }

            item(key = "diagnosis") {
                DiagnosisCard(
                    state = state
                )
            }
        }
    }
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
private fun MouseTestPadCard(
    metrics: MouseLagMetrics,
    onPointerMove: (Long, Boolean, Int) -> Unit,
    onReset: () -> Unit
) {
    var cursorPos by remember { mutableStateOf<Offset?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "1. 鼠标实时回报率与卡顿测试区",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "用蓝牙鼠标在下方方框内持续画圈 5–10 秒（无需按住左键）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                OutlinedButton(
                    onClick = {
                        cursorPos = null
                        onReset()
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text("清零", style = MaterialTheme.typography.labelMedium)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Interactive mouse hover/move pad
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(160.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                    .border(
                        width = 1.dp,
                        color = MaterialTheme.colorScheme.outlineVariant,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                if (event.type == PointerEventType.Move) {
                                    val change = event.changes.firstOrNull() ?: continue
                                    cursorPos = change.position
                                    val isMouse = change.type == PointerType.Mouse
                                    val historicalCount = change.historical.size
                                    onPointerMove(change.uptimeMillis, isMouse, historicalCount)
                                }
                            }
                        }
                    },
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val deltas = metrics.recentDeltasMs
                    if (deltas.isNotEmpty()) {
                        val maxScaleMs = 120f
                        val barCount = 80
                        val visible = deltas.takeLast(barCount)
                        val barWidth = size.width / barCount
                        val padBottom = 8f
                        val chartHeight = size.height - 16f

                        // 50ms warning reference line
                        val warnY = size.height - padBottom - (50f / maxScaleMs) * chartHeight
                        drawLine(
                            color = Color(0xFFD32F2F).copy(alpha = 0.25f),
                            start = Offset(0f, warnY),
                            end = Offset(size.width, warnY),
                            strokeWidth = 2f
                        )

                        visible.forEachIndexed { idx, deltaMs ->
                            val clamped = deltaMs.coerceAtMost(maxScaleMs.toLong()).toFloat()
                            val h = (clamped / maxScaleMs) * chartHeight
                            val barColor = when {
                                deltaMs >= MouseLagAnalyzer.SEVERE_STUTTER_THRESHOLD_MS -> Color(0xFFD32F2F)
                                deltaMs >= MouseLagAnalyzer.MILD_STUTTER_THRESHOLD_MS -> Color(0xFFEF6C00)
                                else -> Color(0xFF2E7D32)
                            }
                            drawRect(
                                color = barColor.copy(alpha = 0.78f),
                                topLeft = Offset(idx * barWidth + 1f, size.height - padBottom - h),
                                size = Size((barWidth - 2f).coerceAtLeast(2f), h.coerceAtLeast(3f))
                            )
                        }
                    }

                    cursorPos?.let { pos ->
                        drawCircle(
                            color = Color(0xFF1565C0).copy(alpha = 0.25f),
                            radius = 22f,
                            center = pos
                        )
                        drawCircle(
                            color = Color(0xFF1565C0),
                            radius = 7f,
                            center = pos
                        )
                    }
                }

                if (metrics.sampleCount == 0) {
                    Text(
                        text = "请在此区域内持续移动鼠标指针",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "实测回报率",
                    value = if (metrics.sampleCount > 0) "${metrics.pollingRateHz.roundToInt()} Hz" else "--",
                    highlightColor = when {
                        metrics.sampleCount == 0 -> MaterialTheme.colorScheme.onSurface
                        metrics.pollingRateHz >= 70.0 -> Color(0xFF2E7D32)
                        metrics.pollingRateHz >= 45.0 -> Color(0xFFEF6C00)
                        else -> Color(0xFFD32F2F)
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "平均 / P95",
                    value = if (metrics.sampleCount > 0) {
                        "${metrics.avgDeltaMs.roundToInt()} / ${metrics.p95DeltaMs}ms"
                    } else {
                        "--"
                    },
                    highlightColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "最大卡顿",
                    value = if (metrics.sampleCount > 0) "${metrics.maxDeltaMs} ms" else "--",
                    highlightColor = when {
                        metrics.sampleCount == 0 -> MaterialTheme.colorScheme.onSurface
                        metrics.maxDeltaMs >= 80 -> Color(0xFFD32F2F)
                        metrics.maxDeltaMs >= 25 -> Color(0xFFEF6C00)
                        else -> Color(0xFF2E7D32)
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "采样 ${metrics.sampleCount} 次 · 轻度抖动(25–79ms): ${metrics.mildStutterCount} · 严重卡顿(≥80ms): ${metrics.severeStutterCount} · 绿≤24ms / 橙25-79ms / 红≥80ms",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun MetricTile(
    label: String,
    value: String,
    highlightColor: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
        shape = RoundedCornerShape(12.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = highlightColor
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun BleLinkMonitorCard(
    state: MouseLagUiState,
    availableDevices: List<BluetoothDeviceBattery>,
    onSelectDevice: (BluetoothDeviceBattery) -> Unit,
    onToggleBleMonitor: () -> Unit
) {
    val validRssi = state.bleSamples.mapNotNull { it.rssiDbm }
    val validRtt = state.bleSamples.mapNotNull { it.rttMs }
    val latestRssi = validRssi.lastOrNull()
    val latestRtt = validRtt.lastOrNull()
    val avgRtt = validRtt.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val maxRtt = validRtt.maxOrNull()

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "2. BLE 链路信号与延迟监测 (RSSI / RTT)",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = state.bleStatusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Button(
                    onClick = onToggleBleMonitor,
                    enabled = state.selectedDeviceAddress != null,
                    colors = if (state.isBleMonitoring) {
                        ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F))
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = if (state.isBleMonitoring) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (state.isBleMonitoring) "停止" else "开始监测")
                }
            }

            if (availableDevices.isNotEmpty()) {
                Spacer(modifier = Modifier.height(10.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    availableDevices.forEach { device ->
                        FilterChip(
                            selected = device.address == state.selectedDeviceAddress,
                            onClick = { onSelectDevice(device) },
                            label = {
                                Text(
                                    text = if (device.isConnected) "${device.name} (已连)" else device.name
                                )
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricTile(
                    label = "实时 RSSI",
                    value = latestRssi?.let { "$it dBm" } ?: "--",
                    highlightColor = when {
                        latestRssi == null -> MaterialTheme.colorScheme.onSurface
                        latestRssi >= -70 -> Color(0xFF2E7D32)
                        latestRssi >= -82 -> Color(0xFFEF6C00)
                        else -> Color(0xFFD32F2F)
                    },
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "实时 / 平均 RTT",
                    value = if (latestRtt != null && avgRtt != null) "${latestRtt} / ${avgRtt}ms" else "--",
                    highlightColor = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                MetricTile(
                    label = "峰值 RTT",
                    value = maxRtt?.let { "$it ms" } ?: "--",
                    highlightColor = when {
                        maxRtt == null -> MaterialTheme.colorScheme.onSurface
                        maxRtt >= 180 -> Color(0xFFD32F2F)
                        maxRtt >= 80 -> Color(0xFFEF6C00)
                        else -> Color(0xFF2E7D32)
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            if (latestRssi != null) {
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "信号评估：${MouseLagAnalyzer.classifyRssiLabel(latestRssi)} · 已采样 ${state.bleSamples.size} 次",
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun DiagnosisCard(state: MouseLagUiState) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = "3. 环境干扰检查与智能诊断",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = "当前 Wi-Fi 频段：${state.wifiBand.label}${state.wifiFrequencyMhz?.let { " ($it MHz)" } ?: ""}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "蓝牙音频共存：${if (state.hasConnectedBtAudio) "已同时连接蓝牙耳机/音箱" else "未连接蓝牙音频设备"}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            state.diagnosis.forEach { item ->
                DiagnosisRow(item = item)
            }
        }
    }
}

@Composable
private fun DiagnosisRow(item: DiagnosisItem) {
    val tint = if (item.isWarning) Color(0xFFD32F2F) else Color(0xFF2E7D32)
    val bg = tint.copy(alpha = 0.10f)

    Surface(
        color = bg,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.Top
        ) {
            Icon(
                imageVector = if (item.isWarning) Icons.Rounded.WarningAmber else Icons.Rounded.CheckCircle,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = tint
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = item.detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
