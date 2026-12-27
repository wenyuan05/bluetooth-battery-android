package com.example.bluetoothbattery

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.example.bluetoothbattery.ui.BluetoothBatteryViewModel
import com.example.bluetoothbattery.ui.GattDiagnosticScreen
import com.example.bluetoothbattery.ui.MainScreen
import com.example.bluetoothbattery.ui.MouseLagScreen
import com.example.bluetoothbattery.ui.theme.BluetoothBatteryTheme

class MainActivity : ComponentActivity() {

    private val viewModel: BluetoothBatteryViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refresh()
    }

    private val enableBluetoothLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            BluetoothBatteryTheme {
                val uiState by viewModel.uiState.collectAsState()
                val diagnosticState = uiState.diagnostic
                val mouseLagState = uiState.mouseLag

                when {
                    mouseLagState != null -> {
                        MouseLagScreen(
                            state = mouseLagState,
                            availableDevices = uiState.allDevices,
                            onBack = { viewModel.closeMouseLagTest() },
                            onSelectDevice = { viewModel.selectMouseLagDevice(it) },
                            onPointerMove = { timeMs, isMouse, hist ->
                                viewModel.recordPointerMove(timeMs, isMouse, hist)
                            },
                            onResetMetrics = { viewModel.resetMouseLagMetrics() },
                            onToggleBleMonitor = { viewModel.toggleBleLinkMonitor() }
                        )
                    }

                    diagnosticState != null -> {
                        GattDiagnosticScreen(
                            state = diagnosticState,
                            onBack = { viewModel.closeDiagnostic() },
                            onRescan = { viewModel.rescanDiagnostic() }
                        )
                    }

                    else -> {
                        MainScreen(
                            uiState = uiState,
                            onRefresh = { viewModel.refresh() },
                            onToggleConnectedOnly = { viewModel.toggleConnectedOnly(it) },
                            onProbeBle = { viewModel.probeBleBattery(it) },
                            onInspectGatt = { viewModel.openDiagnostic(it) },
                            onOpenMouseLagTest = { viewModel.openMouseLagTest(it) },
                            onRequestPermission = { requestBluetoothPermissions() },
                            onEnableBluetooth = { requestEnableBluetooth() },
                            onOpenBluetoothSettings = {
                                startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                            },
                            onOpenAppSettings = {
                                val intent = Intent(
                                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                    Uri.fromParts("package", packageName, null)
                                )
                                startActivity(intent)
                            },
                            onClearStatusMessage = { viewModel.clearStatusMessage() }
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val state = viewModel.uiState.value
        if (state.diagnostic == null && state.mouseLag == null) {
            viewModel.refresh(autoProbeBle = false)
        }
    }

    private fun requestBluetoothPermissions() {
        val permissions = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.BLUETOOTH)
        }
        permissionLauncher.launch(permissions)
    }

    private fun requestEnableBluetooth() {
        runCatching {
            enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }.onFailure {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }
    }
}
