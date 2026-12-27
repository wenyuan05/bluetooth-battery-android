package com.example.bluetoothbattery.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryAlert
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.bluetoothbattery.model.BluetoothDeviceBattery
import com.example.bluetoothbattery.model.DeviceCategory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    uiState: BluetoothBatteryUiState,
    onRefresh: () -> Unit,
    onToggleConnectedOnly: (Boolean) -> Unit,
    onProbeBle: (String) -> Unit,
    onInspectGatt: (BluetoothDeviceBattery) -> Unit,
    onOpenMouseLagTest: (BluetoothDeviceBattery?) -> Unit,
    onRequestPermission: () -> Unit,
    onEnableBluetooth: () -> Unit,
    onOpenBluetoothSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onClearStatusMessage: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.statusMessage) {
        val msg = uiState.statusMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        onClearStatusMessage()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "蓝牙电量",
                        fontWeight = FontWeight.SemiBold
                    )
                },
                actions = {
                    IconButton(onClick = { onOpenMouseLagTest(null) }) {
                        Icon(
                            imageVector = Icons.Rounded.Speed,
                            contentDescription = "鼠标卡顿检测"
                        )
                    }
                    IconButton(onClick = onOpenBluetoothSettings) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "系统蓝牙设置"
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        enabled = !uiState.isRefreshing
                    ) {
                        if (uiState.isRefreshing) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Refresh,
                                contentDescription = "刷新"
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when {
                !uiState.isBluetoothSupported -> {
                    EmptyStateView(
                        icon = Icons.Rounded.BluetoothDisabled,
                        title = "当前设备不支持蓝牙",
                        subtitle = "未检测到可用的蓝牙硬件适配器。"
                    )
                }

                !uiState.hasPermission -> {
                    EmptyStateView(
                        icon = Icons.Rounded.Bluetooth,
                        title = "需要蓝牙连接权限",
                        subtitle = "请授予「附近的设备 / 蓝牙」权限，以读取已连接蓝牙设备的名称与电量信息。",
                        primaryActionText = "授予权限",
                        onPrimaryAction = onRequestPermission,
                        secondaryActionText = "打开应用设置",
                        onSecondaryAction = onOpenAppSettings
                    )
                }

                !uiState.isBluetoothEnabled -> {
                    EmptyStateView(
                        icon = Icons.Rounded.BluetoothDisabled,
                        title = "蓝牙未开启",
                        subtitle = "开启蓝牙后即可查看已连接设备的实时电量。",
                        primaryActionText = "开启蓝牙",
                        onPrimaryAction = onEnableBluetooth,
                        secondaryActionText = "打开系统蓝牙设置",
                        onSecondaryAction = onOpenBluetoothSettings
                    )
                }

                else -> {
                    DeviceListContent(
                        uiState = uiState,
                        onToggleConnectedOnly = onToggleConnectedOnly,
                        onProbeBle = onProbeBle,
                        onInspectGatt = onInspectGatt,
                        onOpenMouseLagTest = onOpenMouseLagTest,
                        onOpenBluetoothSettings = onOpenBluetoothSettings
                    )
                }
            }
        }
    }
}

@Composable
private fun DeviceListContent(
    uiState: BluetoothBatteryUiState,
    onToggleConnectedOnly: (Boolean) -> Unit,
    onProbeBle: (String) -> Unit,
    onInspectGatt: (BluetoothDeviceBattery) -> Unit,
    onOpenMouseLagTest: (BluetoothDeviceBattery?) -> Unit,
    onOpenBluetoothSettings: () -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(key = "summary") {
            SummaryCard(
                connectedCount = uiState.connectedCount,
                totalPairedCount = uiState.allDevices.size,
                lowBatteryCount = uiState.lowBatteryCount
            )
        }

        item(key = "filters") {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = uiState.showConnectedOnly,
                    onClick = { onToggleConnectedOnly(true) },
                    label = { Text("仅已连接 (${uiState.connectedCount})") }
                )
                FilterChip(
                    selected = !uiState.showConnectedOnly,
                    onClick = { onToggleConnectedOnly(false) },
                    label = { Text("全部已配对 (${uiState.allDevices.size})") }
                )
                Spacer(modifier = Modifier.weight(1f))
                OutlinedButton(
                    onClick = { onOpenMouseLagTest(null) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Speed,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("卡顿检测", style = MaterialTheme.typography.labelMedium)
                }
            }
        }

        if (uiState.visibleDevices.isEmpty()) {
            item(key = "empty") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BluetoothConnected,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = if (uiState.showConnectedOnly) {
                                "暂无已连接的蓝牙设备"
                            } else {
                                "暂无已配对的蓝牙设备"
                            },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "连接蓝牙耳机、音箱、手环或键鼠后，电量会自动显示在这里。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (uiState.showConnectedOnly && uiState.allDevices.isNotEmpty()) {
                                OutlinedButton(onClick = { onToggleConnectedOnly(false) }) {
                                    Text("查看已配对设备")
                                }
                            }
                            Button(onClick = onOpenBluetoothSettings) {
                                Text("去连接蓝牙")
                            }
                        }
                    }
                }
            }
        } else {
            items(
                items = uiState.visibleDevices,
                key = { it.address }
            ) { device ->
                DeviceBatteryCard(
                    device = device,
                    onProbeBle = { onProbeBle(device.address) },
                    onInspectGatt = { onInspectGatt(device) }
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(
    connectedCount: Int,
    totalPairedCount: Int,
    lowBatteryCount: Int
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "当前已连接 $connectedCount 台设备",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (lowBatteryCount > 0) {
                        "有 $lowBatteryCount 台设备电量低于 20%，建议及时充电"
                    } else {
                        "共发现 $totalPairedCount 台已配对设备 · 实时监听电量广播"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                )
            }
            Spacer(modifier = Modifier.width(12.dp))
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(CircleShape)
                    .background(
                        if (lowBatteryCount > 0) {
                            Color(0xFFD32F2F).copy(alpha = 0.16f)
                        } else {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                        }
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (lowBatteryCount > 0) {
                        Icons.Rounded.BatteryAlert
                    } else {
                        Icons.Rounded.BatteryChargingFull
                    },
                    contentDescription = null,
                    tint = if (lowBatteryCount > 0) {
                        Color(0xFFD32F2F)
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
            }
        }
    }
}

@Composable
private fun DeviceBatteryCard(
    device: BluetoothDeviceBattery,
    onProbeBle: () -> Unit,
    onInspectGatt: () -> Unit
) {
    val batteryColor = batteryLevelColor(device.batteryLevel)
    val timeFormatter = remember { SimpleDateFormat("HH:mm:ss", Locale.getDefault()) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = if (device.isConnected) 2.dp else 0.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (device.isConnected) {
                MaterialTheme.colorScheme.surface
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(
                            if (device.isConnected) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            }
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = categoryIcon(device.category),
                        contentDescription = device.category.label,
                        tint = if (device.isConnected) {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = device.name,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        StatusPill(isConnected = device.isConnected)
                    }
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "${device.category.label} · ${device.address}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = device.batteryLevel?.let { "$it%" } ?: "--",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = batteryColor
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            LinearProgressIndicator(
                progress = { (device.batteryLevel ?: 0) / 100f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = batteryColor,
                trackColor = MaterialTheme.colorScheme.surfaceVariant
            )

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "${device.batterySource.label} · 更新于 ${timeFormatter.format(Date(device.lastUpdatedMillis))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = onInspectGatt,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text("GATT 诊断", style = MaterialTheme.typography.labelMedium)
                    }

                    AnimatedVisibility(visible = device.isConnected) {
                        TextButton(
                            onClick = onProbeBle,
                            enabled = !device.isProbingBle,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            if (device.isProbingBle) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("探测中", style = MaterialTheme.typography.labelMedium)
                            } else {
                                Text("BLE 探测", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(isConnected: Boolean) {
    val bgColor = if (isConnected) {
        Color(0xFF2E7D32).copy(alpha = 0.14f)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
    }
    val textColor = if (isConnected) {
        Color(0xFF2E7D32)
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = if (isConnected) "已连接" else "未连接",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
private fun EmptyStateView(
    icon: ImageVector,
    title: String,
    subtitle: String,
    primaryActionText: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    secondaryActionText: String? = null,
    onSecondaryAction: (() -> Unit)? = null
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            modifier = Modifier.size(64.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center
        )
        if (primaryActionText != null && onPrimaryAction != null) {
            Spacer(modifier = Modifier.height(24.dp))
            Button(onClick = onPrimaryAction) {
                Text(primaryActionText)
            }
        }
        if (secondaryActionText != null && onSecondaryAction != null) {
            Spacer(modifier = Modifier.height(8.dp))
            TextButton(onClick = onSecondaryAction) {
                Text(secondaryActionText)
            }
        }
    }
}

@Composable
private fun batteryLevelColor(level: Int?): Color {
    return when {
        level == null -> MaterialTheme.colorScheme.onSurfaceVariant
        level <= 20 -> Color(0xFFD32F2F)
        level <= 50 -> Color(0xFFEF6C00)
        else -> Color(0xFF2E7D32)
    }
}

private fun categoryIcon(category: DeviceCategory): ImageVector {
    return when (category) {
        DeviceCategory.AUDIO -> Icons.Rounded.Headphones
        DeviceCategory.PERIPHERAL -> Icons.Rounded.Keyboard
        DeviceCategory.WEARABLE -> Icons.Rounded.Watch
        DeviceCategory.PHONE -> Icons.Rounded.Smartphone
        DeviceCategory.COMPUTER -> Icons.Rounded.Computer
        DeviceCategory.OTHER -> Icons.Rounded.Bluetooth
    }
}
