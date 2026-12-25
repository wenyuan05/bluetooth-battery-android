package com.example.bluetoothbattery.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.bluetoothbattery.model.BatterySource
import com.example.bluetoothbattery.model.BatteryUtils
import com.example.bluetoothbattery.model.BluetoothDeviceBattery
import com.example.bluetoothbattery.model.DeviceCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

sealed interface BluetoothEvent {
    data class BatteryBroadcast(val address: String, val level: Int?) : BluetoothEvent
    data object ConnectionOrStateChanged : BluetoothEvent
}

class BluetoothBatteryRepository(private val context: Context) {

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    fun isBluetoothSupported(): Boolean = bluetoothAdapter != null

    fun isBluetoothEnabled(): Boolean = bluetoothAdapter?.isEnabled == true

    fun hasBluetoothPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.BLUETOOTH
            ) == PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * Observes system Bluetooth broadcasts: battery level changes, ACL connect/disconnect,
     * and adapter state changes.
     */
    fun observeBluetoothEvents(): Flow<BluetoothEvent> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    ACTION_BATTERY_LEVEL_CHANGED -> {
                        val device = extractBluetoothDevice(intent) ?: return
                        val rawLevel = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                        val normalized = BatteryUtils.normalizeSystemBatteryLevel(rawLevel)
                        trySend(BluetoothEvent.BatteryBroadcast(device.address, normalized))
                    }

                    BluetoothDevice.ACTION_ACL_CONNECTED,
                    BluetoothDevice.ACTION_ACL_DISCONNECTED,
                    BluetoothDevice.ACTION_BOND_STATE_CHANGED,
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        trySend(BluetoothEvent.ConnectionOrStateChanged)
                    }
                }
            }
        }

        val filter = IntentFilter().apply {
            addAction(ACTION_BATTERY_LEVEL_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
        }

        ContextCompat.registerReceiver(
            context,
            receiver,
            filter,
            ContextCompat.RECEIVER_EXPORTED
        )

        awaitClose {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    /**
     * Loads all known paired and currently connected Bluetooth devices along with their
     * system-reported battery levels (if available).
     */
    @SuppressLint("MissingPermission")
    suspend fun loadDevices(
        cachedLevels: Map<String, Pair<Int, BatterySource>>
    ): List<BluetoothDeviceBattery> = withContext(Dispatchers.IO) {
        if (!hasBluetoothPermission() || !isBluetoothEnabled()) {
            return@withContext emptyList()
        }

        val adapter = bluetoothAdapter ?: return@withContext emptyList()
        val connectedAddresses = mutableSetOf<String>()
        val deviceMap = linkedMapOf<String, BluetoothDevice>()

        // 1. Connected BLE GATT devices
        runCatching {
            bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty().forEach {
                connectedAddresses.add(it.address)
                deviceMap[it.address] = it
            }
            bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT_SERVER).orEmpty().forEach {
                connectedAddresses.add(it.address)
                deviceMap[it.address] = it
            }
        }

        // 2. Connected Classic Audio profiles (A2DP & HFP Headset)
        queryConnectedProfileDevices(adapter, BluetoothProfile.A2DP).forEach {
            connectedAddresses.add(it.address)
            deviceMap[it.address] = it
        }
        queryConnectedProfileDevices(adapter, BluetoothProfile.HEADSET).forEach {
            connectedAddresses.add(it.address)
            deviceMap[it.address] = it
        }

        // 3. Bonded devices (also check hidden isConnected() for HID mice/keyboards/controllers)
        runCatching { adapter.bondedDevices.orEmpty() }
            .getOrDefault(emptySet())
            .forEach { device ->
                deviceMap.putIfAbsent(device.address, device)
                if (isDeviceConnectedViaReflection(device)) {
                    connectedAddresses.add(device.address)
                }
            }

        val now = System.currentTimeMillis()
        val result = deviceMap.values.map { device ->
            val isConnected = device.address in connectedAddresses
            val systemBattery = readSystemBatteryLevel(device)
            val cached = cachedLevels[device.address]

            val (level, source) = when {
                systemBattery != null -> systemBattery to BatterySource.SYSTEM
                isConnected && cached != null -> cached
                else -> null to BatterySource.UNKNOWN
            }

            val displayName = runCatching { device.name }.getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: "未命名设备 (${device.address.takeLast(5)})"

            val majorClass = runCatching { device.bluetoothClass?.majorDeviceClass }.getOrNull()

            BluetoothDeviceBattery(
                address = device.address,
                name = displayName,
                category = DeviceCategory.fromMajorDeviceClass(majorClass),
                isConnected = isConnected,
                batteryLevel = level,
                batterySource = source,
                lastUpdatedMillis = now
            )
        }

        BatteryUtils.sortDevices(result)
    }

    /**
     * Connects to a device over BLE GATT to read the standard Battery Service (0x180F)
     * Battery Level characteristic (0x2A19), then cleanly disconnects and closes GATT.
     */
    @SuppressLint("MissingPermission")
    suspend fun readBleBatteryLevel(address: String, timeoutMs: Long = 6_000L): Int? =
        withContext(Dispatchers.IO) {
            if (!hasBluetoothPermission() || !isBluetoothEnabled()) return@withContext null
            val device = runCatching { bluetoothAdapter?.getRemoteDevice(address) }.getOrNull()
                ?: return@withContext null

            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    var gattRef: BluetoothGatt? = null

                    fun finish(level: Int?) {
                        runCatching {
                            gattRef?.disconnect()
                            gattRef?.close()
                        }
                        gattRef = null
                        if (cont.isActive) {
                            cont.resume(level)
                        }
                    }

                    val callback = object : BluetoothGattCallback() {
                        override fun onConnectionStateChange(
                            gatt: BluetoothGatt,
                            status: Int,
                            newState: Int
                        ) {
                            if (status == BluetoothGatt.GATT_SUCCESS &&
                                newState == BluetoothProfile.STATE_CONNECTED
                            ) {
                                if (!gatt.discoverServices()) {
                                    finish(null)
                                }
                            } else if (newState == BluetoothProfile.STATE_DISCONNECTED ||
                                status != BluetoothGatt.GATT_SUCCESS
                            ) {
                                finish(null)
                            }
                        }

                        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                            if (status != BluetoothGatt.GATT_SUCCESS) {
                                finish(null)
                                return
                            }
                            val batteryService = gatt.getService(BATTERY_SERVICE_UUID)
                            val batteryChar =
                                batteryService?.getCharacteristic(BATTERY_LEVEL_CHAR_UUID)
                            if (batteryChar == null || !gatt.readCharacteristic(batteryChar)) {
                                finish(null)
                            }
                        }

                        @Suppress("DEPRECATION")
                        @Deprecated("Deprecated in API 33")
                        override fun onCharacteristicRead(
                            gatt: BluetoothGatt,
                            characteristic: BluetoothGattCharacteristic,
                            status: Int
                        ) {
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                                val level = if (status == BluetoothGatt.GATT_SUCCESS) {
                                    BatteryUtils.parseBleBatteryBytes(characteristic.value)
                                } else {
                                    null
                                }
                                finish(level)
                            }
                        }

                        override fun onCharacteristicRead(
                            gatt: BluetoothGatt,
                            characteristic: BluetoothGattCharacteristic,
                            value: ByteArray,
                            status: Int
                        ) {
                            val level = if (status == BluetoothGatt.GATT_SUCCESS) {
                                BatteryUtils.parseBleBatteryBytes(value)
                            } else {
                                null
                            }
                            finish(level)
                        }
                    }

                    gattRef = runCatching {
                        device.connectGatt(
                            context,
                            false,
                            callback,
                            BluetoothDevice.TRANSPORT_LE
                        )
                    }.getOrNull()

                    if (gattRef == null) {
                        finish(null)
                    }

                    cont.invokeOnCancellation {
                        runCatching {
                            gattRef?.disconnect()
                            gattRef?.close()
                        }
                        gattRef = null
                    }
                }
            }
        }

    @SuppressLint("MissingPermission")
    private suspend fun queryConnectedProfileDevices(
        adapter: BluetoothAdapter,
        profile: Int
    ): List<BluetoothDevice> = withTimeoutOrNull(1_500L) {
        suspendCancellableCoroutine { cont ->
            val listener = object : BluetoothProfile.ServiceListener {
                override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
                    val devices = runCatching { proxy.connectedDevices }.getOrDefault(emptyList())
                    runCatching { adapter.closeProfileProxy(profileId, proxy) }
                    if (cont.isActive) {
                        cont.resume(devices)
                    }
                }

                override fun onServiceDisconnected(profileId: Int) {
                    // No-op; timeout handles disconnected service
                }
            }

            val requested = runCatching {
                adapter.getProfileProxy(context, listener, profile)
            }.getOrDefault(false)

            if (!requested && cont.isActive) {
                cont.resume(emptyList())
            }
        }
    } ?: emptyList()

    private fun isDeviceConnectedViaReflection(device: BluetoothDevice): Boolean {
        return runCatching {
            val method = device.javaClass.getMethod("isConnected")
            (method.invoke(device) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun readSystemBatteryLevel(device: BluetoothDevice): Int? {
        return runCatching {
            val method = device.javaClass.getMethod("getBatteryLevel")
            val raw = method.invoke(device) as? Int
            BatteryUtils.normalizeSystemBatteryLevel(raw)
        }.getOrNull()
    }

    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    companion object {
        private const val ACTION_BATTERY_LEVEL_CHANGED =
            "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
        private const val EXTRA_BATTERY_LEVEL =
            "android.bluetooth.device.extra.BATTERY_LEVEL"

        val BATTERY_SERVICE_UUID: UUID =
            UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
        val BATTERY_LEVEL_CHAR_UUID: UUID =
            UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    }
}
