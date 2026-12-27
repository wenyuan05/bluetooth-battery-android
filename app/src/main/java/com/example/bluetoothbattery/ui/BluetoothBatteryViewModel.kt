package com.example.bluetoothbattery.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bluetoothbattery.data.BluetoothBatteryRepository
import com.example.bluetoothbattery.data.BluetoothEvent
import com.example.bluetoothbattery.model.BatterySource
import com.example.bluetoothbattery.model.BatteryUtils
import com.example.bluetoothbattery.model.BleLinkSample
import com.example.bluetoothbattery.model.BluetoothDeviceBattery
import com.example.bluetoothbattery.model.DeviceCategory
import com.example.bluetoothbattery.model.DiagnosisItem
import com.example.bluetoothbattery.model.GattInspectionResult
import com.example.bluetoothbattery.model.MouseLagAnalyzer
import com.example.bluetoothbattery.model.MouseLagMetrics
import com.example.bluetoothbattery.model.WifiBand
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class GattDiagnosticUiState(
    val targetDeviceName: String,
    val targetDeviceAddress: String,
    val isScanning: Boolean = true,
    val result: GattInspectionResult? = null
)

data class MouseLagUiState(
    val selectedDeviceAddress: String? = null,
    val selectedDeviceName: String? = null,
    val wifiFrequencyMhz: Int? = null,
    val wifiBand: WifiBand = WifiBand.UNKNOWN,
    val hasConnectedBtAudio: Boolean = false,
    val metrics: MouseLagMetrics = MouseLagMetrics(),
    val isBleMonitoring: Boolean = false,
    val bleStatusText: String = "未启动 BLE 链路监测",
    val bleSamples: List<BleLinkSample> = emptyList(),
    val diagnosis: List<DiagnosisItem> = emptyList()
)

data class BluetoothBatteryUiState(
    val isBluetoothSupported: Boolean = true,
    val isBluetoothEnabled: Boolean = false,
    val hasPermission: Boolean = false,
    val isRefreshing: Boolean = false,
    val showConnectedOnly: Boolean = true,
    val allDevices: List<BluetoothDeviceBattery> = emptyList(),
    val statusMessage: String? = null,
    val diagnostic: GattDiagnosticUiState? = null,
    val mouseLag: MouseLagUiState? = null
) {
    val visibleDevices: List<BluetoothDeviceBattery>
        get() = if (showConnectedOnly) {
            allDevices.filter { it.isConnected }
        } else {
            allDevices
        }

    val connectedCount: Int
        get() = allDevices.count { it.isConnected }

    val lowBatteryCount: Int
        get() = allDevices.count { it.isConnected && it.isLowBattery }
}

class BluetoothBatteryViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = BluetoothBatteryRepository(application.applicationContext)

    private val _uiState = MutableStateFlow(BluetoothBatteryUiState())
    val uiState: StateFlow<BluetoothBatteryUiState> = _uiState.asStateFlow()

    // Cache of broadcast or BLE-discovered battery levels keyed by MAC address
    private val cachedLevels = mutableMapOf<String, Pair<Int, BatterySource>>()
    private var refreshJob: Job? = null
    private var diagnosticJob: Job? = null
    private var bleMonitorJob: Job? = null

    // Pointer jitter sampling buffers for mouse lag screen
    private val pointerDeltas = ArrayList<Long>(512)
    private var lastPointerEventTimeMs: Long? = null
    private var batchedEvents = 0
    private var mouseEvents = 0

    init {
        observeEvents()
        refresh()
    }

    private fun observeEvents() {
        viewModelScope.launch {
            repository.observeBluetoothEvents().collect { event ->
                when (event) {
                    is BluetoothEvent.BatteryBroadcast -> {
                        val level = event.level
                        if (level != null) {
                            cachedLevels[event.address] = level to BatterySource.BROADCAST
                            updateDeviceInState(
                                address = event.address,
                                batteryLevel = level,
                                source = BatterySource.BROADCAST
                            )
                        }
                    }

                    BluetoothEvent.ConnectionOrStateChanged -> {
                        refresh()
                    }
                }
            }
        }
    }

    fun refresh(autoProbeBle: Boolean = true) {
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            val supported = repository.isBluetoothSupported()
            val enabled = repository.isBluetoothEnabled()
            val hasPerm = repository.hasBluetoothPermission()

            _uiState.update {
                it.copy(
                    isBluetoothSupported = supported,
                    isBluetoothEnabled = enabled,
                    hasPermission = hasPerm,
                    isRefreshing = supported && enabled && hasPerm,
                    statusMessage = null
                )
            }

            if (!supported || !enabled || !hasPerm) {
                _uiState.update { it.copy(allDevices = emptyList(), isRefreshing = false) }
                return@launch
            }

            val devices = repository.loadDevices(cachedLevels)
            _uiState.update {
                it.copy(
                    allDevices = devices,
                    isRefreshing = false
                )
            }

            // Automatically probe BLE Battery Service for connected devices with unknown battery
            if (autoProbeBle) {
                devices.filter { it.isConnected && it.batteryLevel == null }.forEach { device ->
                    probeBleBattery(device.address, silent = true)
                }
            }
        }
    }

    fun probeBleBattery(address: String, silent: Boolean = false) {
        viewModelScope.launch {
            setProbingState(address, true)
            val level = repository.readBleBatteryLevel(address)
            setProbingState(address, false)

            if (level != null) {
                cachedLevels[address] = level to BatterySource.BLE_GATT
                updateDeviceInState(address, level, BatterySource.BLE_GATT)
                if (!silent) {
                    _uiState.update { it.copy(statusMessage = "已通过 BLE 读取最新电量：$level%") }
                }
            } else if (!silent) {
                _uiState.update {
                    it.copy(statusMessage = "该设备未开放标准 BLE 电量服务 (0x180F)")
                }
            }
        }
    }

    fun openDiagnostic(device: BluetoothDeviceBattery) {
        startGattInspection(device.name, device.address)
    }

    fun rescanDiagnostic() {
        val current = _uiState.value.diagnostic ?: return
        startGattInspection(current.targetDeviceName, current.targetDeviceAddress)
    }

    fun closeDiagnostic() {
        diagnosticJob?.cancel()
        diagnosticJob = null
        _uiState.update { it.copy(diagnostic = null) }
    }

    // --- Mouse Lag & Stutter Diagnostic ---

    fun openMouseLagTest(preferredDevice: BluetoothDeviceBattery? = null) {
        bleMonitorJob?.cancel()
        bleMonitorJob = null
        resetPointerBuffers()

        val devices = _uiState.value.allDevices
        val target = preferredDevice
            ?: devices.firstOrNull { it.isConnected && it.category == DeviceCategory.PERIPHERAL }
            ?: devices.firstOrNull { it.isConnected }
            ?: devices.firstOrNull { it.category == DeviceCategory.PERIPHERAL }

        val wifiFreq = repository.getWifiFrequencyMhz()
        val wifiBand = MouseLagAnalyzer.classifyWifiFrequency(wifiFreq)
        val hasAudio = devices.any { it.isConnected && it.category == DeviceCategory.AUDIO }
        val metrics = MouseLagMetrics()
        val diagnosis = MouseLagAnalyzer.buildDiagnosis(
            metrics = metrics,
            bleSamples = emptyList(),
            wifiBand = wifiBand,
            hasConnectedBtAudio = hasAudio
        )

        _uiState.update {
            it.copy(
                mouseLag = MouseLagUiState(
                    selectedDeviceAddress = target?.address,
                    selectedDeviceName = target?.name,
                    wifiFrequencyMhz = wifiFreq,
                    wifiBand = wifiBand,
                    hasConnectedBtAudio = hasAudio,
                    metrics = metrics,
                    diagnosis = diagnosis
                )
            )
        }
    }

    fun closeMouseLagTest() {
        bleMonitorJob?.cancel()
        bleMonitorJob = null
        resetPointerBuffers()
        _uiState.update { it.copy(mouseLag = null) }
    }

    fun selectMouseLagDevice(device: BluetoothDeviceBattery) {
        stopBleLinkMonitor()
        _uiState.update { state ->
            val lag = state.mouseLag ?: return@update state
            val updated = lag.copy(
                selectedDeviceAddress = device.address,
                selectedDeviceName = device.name,
                bleSamples = emptyList(),
                bleStatusText = "未启动 BLE 链路监测"
            )
            state.copy(mouseLag = recomputeLagDiagnosis(updated))
        }
    }

    fun recordPointerMove(eventTimeMs: Long, isMouse: Boolean, historicalCount: Int) {
        if (_uiState.value.mouseLag == null) return
        if (isMouse) mouseEvents++
        if (historicalCount > 0) batchedEvents++

        val prev = lastPointerEventTimeMs
        lastPointerEventTimeMs = eventTimeMs
        if (prev != null) {
            val delta = eventTimeMs - prev
            if (delta in 1L..MouseLagAnalyzer.IDLE_GAP_CUTOFF_MS) {
                pointerDeltas.add(delta)
                if (pointerDeltas.size > 1000) {
                    pointerDeltas.removeAt(0)
                }
            }
        }

        val metrics = MouseLagAnalyzer.computeMetrics(
            deltasMs = pointerDeltas,
            batchedEventCount = batchedEvents,
            mouseEventCount = mouseEvents
        )

        _uiState.update { state ->
            val lag = state.mouseLag ?: return@update state
            state.copy(mouseLag = recomputeLagDiagnosis(lag.copy(metrics = metrics)))
        }
    }

    fun resetMouseLagMetrics() {
        resetPointerBuffers()
        val wifiFreq = repository.getWifiFrequencyMhz()
        val wifiBand = MouseLagAnalyzer.classifyWifiFrequency(wifiFreq)
        val hasAudio = _uiState.value.allDevices.any { it.isConnected && it.category == DeviceCategory.AUDIO }

        _uiState.update { state ->
            val lag = state.mouseLag ?: return@update state
            val updated = lag.copy(
                wifiFrequencyMhz = wifiFreq,
                wifiBand = wifiBand,
                hasConnectedBtAudio = hasAudio,
                metrics = MouseLagMetrics(),
                bleSamples = emptyList()
            )
            state.copy(mouseLag = recomputeLagDiagnosis(updated))
        }
    }

    fun toggleBleLinkMonitor() {
        val lag = _uiState.value.mouseLag ?: return
        if (lag.isBleMonitoring) {
            stopBleLinkMonitor()
        } else {
            val address = lag.selectedDeviceAddress ?: return
            startBleLinkMonitor(address)
        }
    }

    private fun startBleLinkMonitor(address: String) {
        bleMonitorJob?.cancel()
        _uiState.update { state ->
            val lag = state.mouseLag ?: return@update state
            state.copy(
                mouseLag = lag.copy(
                    isBleMonitoring = true,
                    bleSamples = emptyList(),
                    bleStatusText = "正在连接 BLE 链路..."
                )
            )
        }
        bleMonitorJob = viewModelScope.launch {
            repository.observeBleLinkQuality(address).collect { sample ->
                _uiState.update { state ->
                    val lag = state.mouseLag ?: return@update state
                    val nextSamples = if (sample.rssiDbm != null || sample.rttMs != null) {
                        (lag.bleSamples + sample).takeLast(60)
                    } else {
                        lag.bleSamples
                    }
                    val updated = lag.copy(
                        bleStatusText = sample.statusText,
                        bleSamples = nextSamples
                    )
                    state.copy(mouseLag = recomputeLagDiagnosis(updated))
                }
            }
            // Flow completed (e.g. missing permission / adapter off)
            _uiState.update { state ->
                val lag = state.mouseLag ?: return@update state
                state.copy(mouseLag = lag.copy(isBleMonitoring = false))
            }
        }
    }

    private fun stopBleLinkMonitor() {
        bleMonitorJob?.cancel()
        bleMonitorJob = null
        _uiState.update { state ->
            val lag = state.mouseLag ?: return@update state
            state.copy(
                mouseLag = lag.copy(
                    isBleMonitoring = false,
                    bleStatusText = if (lag.bleSamples.isNotEmpty()) {
                        "已停止监测（保留 ${lag.bleSamples.size} 条采样）"
                    } else {
                        "未启动 BLE 链路监测"
                    }
                )
            )
        }
    }

    private fun recomputeLagDiagnosis(lag: MouseLagUiState): MouseLagUiState {
        return lag.copy(
            diagnosis = MouseLagAnalyzer.buildDiagnosis(
                metrics = lag.metrics,
                bleSamples = lag.bleSamples,
                wifiBand = lag.wifiBand,
                hasConnectedBtAudio = lag.hasConnectedBtAudio
            )
        )
    }

    private fun resetPointerBuffers() {
        pointerDeltas.clear()
        lastPointerEventTimeMs = null
        batchedEvents = 0
        mouseEvents = 0
    }

    private fun startGattInspection(name: String, address: String) {
        diagnosticJob?.cancel()
        _uiState.update {
            it.copy(
                diagnostic = GattDiagnosticUiState(
                    targetDeviceName = name,
                    targetDeviceAddress = address,
                    isScanning = true,
                    result = null
                )
            )
        }
        diagnosticJob = viewModelScope.launch {
            val result = repository.inspectGattServices(address = address, deviceName = name)
            val discoveredBattery = result.services
                .flatMap { it.characteristics }
                .firstOrNull { ch ->
                    ch.uuid.equals(
                        BluetoothBatteryRepository.BATTERY_LEVEL_CHAR_UUID.toString(),
                        ignoreCase = true
                    )
                }
                ?.let { BatteryUtils.parseBleBatteryBytes(it.rawBytes) }

            if (discoveredBattery != null) {
                cachedLevels[address] = discoveredBattery to BatterySource.BLE_GATT
                updateDeviceInState(address, discoveredBattery, BatterySource.BLE_GATT)
            }

            _uiState.update { state ->
                val current = state.diagnostic ?: return@update state
                if (current.targetDeviceAddress != address) return@update state
                state.copy(
                    diagnostic = current.copy(
                        isScanning = false,
                        result = result
                    )
                )
            }
        }
    }

    fun toggleConnectedOnly(connectedOnly: Boolean) {
        _uiState.update { it.copy(showConnectedOnly = connectedOnly) }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    private fun setProbingState(address: String, probing: Boolean) {
        _uiState.update { state ->
            state.copy(
                allDevices = state.allDevices.map {
                    if (it.address == address) it.copy(isProbingBle = probing) else it
                }
            )
        }
    }

    private fun updateDeviceInState(
        address: String,
        batteryLevel: Int,
        source: BatterySource
    ) {
        val now = System.currentTimeMillis()
        _uiState.update { state ->
            val updated = state.allDevices.map { device ->
                if (device.address == address) {
                    device.copy(
                        batteryLevel = batteryLevel,
                        batterySource = source,
                        lastUpdatedMillis = now
                    )
                } else {
                    device
                }
            }
            state.copy(allDevices = BatteryUtils.sortDevices(updated))
        }
    }
}
