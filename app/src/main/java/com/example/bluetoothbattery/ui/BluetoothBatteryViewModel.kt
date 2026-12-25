package com.example.bluetoothbattery.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.bluetoothbattery.data.BluetoothBatteryRepository
import com.example.bluetoothbattery.data.BluetoothEvent
import com.example.bluetoothbattery.model.BatterySource
import com.example.bluetoothbattery.model.BatteryUtils
import com.example.bluetoothbattery.model.BluetoothDeviceBattery
import com.example.bluetoothbattery.model.GattInspectionResult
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

data class BluetoothBatteryUiState(
    val isBluetoothSupported: Boolean = true,
    val isBluetoothEnabled: Boolean = false,
    val hasPermission: Boolean = false,
    val isRefreshing: Boolean = false,
    val showConnectedOnly: Boolean = true,
    val allDevices: List<BluetoothDeviceBattery> = emptyList(),
    val statusMessage: String? = null,
    val diagnostic: GattDiagnosticUiState? = null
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
            // If we discovered a valid 0x2A19 Battery Level reading during inspection, update main list too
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
