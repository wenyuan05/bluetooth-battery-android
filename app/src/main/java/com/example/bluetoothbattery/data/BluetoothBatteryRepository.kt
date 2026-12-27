package com.example.bluetoothbattery.data

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.bluetoothbattery.model.BatterySource
import com.example.bluetoothbattery.model.BatteryUtils
import com.example.bluetoothbattery.model.BleLinkSample
import com.example.bluetoothbattery.model.BluetoothDeviceBattery
import com.example.bluetoothbattery.model.DeviceCategory
import com.example.bluetoothbattery.model.GattCharacteristicInfo
import com.example.bluetoothbattery.model.GattInspectionResult
import com.example.bluetoothbattery.model.GattServiceInfo
import com.example.bluetoothbattery.model.KnownGattUuids
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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

    /**
     * Connects to a Bluetooth device over BLE GATT, enumerates all GATT services and
     * characteristics, reads up to [maxReadableChars] readable characteristics sequentially,
     * and returns a complete diagnostic snapshot.
     */
    @SuppressLint("MissingPermission")
    suspend fun inspectGattServices(
        address: String,
        deviceName: String,
        timeoutMs: Long = 12_000L,
        maxReadableChars: Int = 24
    ): GattInspectionResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        if (!hasBluetoothPermission()) {
            return@withContext GattInspectionResult(
                deviceName = deviceName,
                deviceAddress = address,
                connected = false,
                statusMessage = "缺少蓝牙连接权限",
                services = emptyList(),
                elapsedMs = System.currentTimeMillis() - startMs
            )
        }
        if (!isBluetoothEnabled()) {
            return@withContext GattInspectionResult(
                deviceName = deviceName,
                deviceAddress = address,
                connected = false,
                statusMessage = "蓝牙未开启",
                services = emptyList(),
                elapsedMs = System.currentTimeMillis() - startMs
            )
        }
        val device = runCatching { bluetoothAdapter?.getRemoteDevice(address) }.getOrNull()
            ?: return@withContext GattInspectionResult(
                deviceName = deviceName,
                deviceAddress = address,
                connected = false,
                statusMessage = "无法获取目标蓝牙设备对象",
                services = emptyList(),
                elapsedMs = System.currentTimeMillis() - startMs
            )

        val discoveredServices = mutableListOf<BluetoothGattService>()
        val charValues = mutableMapOf<String, ByteArray>()
        val charErrors = mutableMapOf<String, String>()
        var connected = false
        var finalStatus = "连接超时（设备可能处于休眠或不支持 BLE GATT）"

        fun charKey(service: BluetoothGattService, ch: BluetoothGattCharacteristic): String =
            "${service.uuid}:${service.instanceId}:${ch.uuid}:${ch.instanceId}"

        fun buildSnapshot(statusMsg: String): GattInspectionResult {
            val mapped = discoveredServices.map { service ->
                val chars = service.characteristics.orEmpty().map { ch ->
                    val key = charKey(service, ch)
                    GattCharacteristicInfo(
                        uuid = ch.uuid.toString(),
                        name = KnownGattUuids.characteristicName(ch.uuid),
                        properties = ch.properties,
                        rawBytes = charValues[key],
                        readError = charErrors[key]
                    )
                }
                GattServiceInfo(
                    uuid = service.uuid.toString(),
                    name = KnownGattUuids.serviceName(service.uuid),
                    isPrimary = service.type == BluetoothGattService.SERVICE_TYPE_PRIMARY,
                    characteristics = chars
                )
            }
            return GattInspectionResult(
                deviceName = deviceName,
                deviceAddress = address,
                connected = connected,
                statusMessage = statusMsg,
                services = mapped,
                elapsedMs = System.currentTimeMillis() - startMs
            )
        }

        val completedResult = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<GattInspectionResult> { cont ->
                var gattRef: BluetoothGatt? = null
                val readQueue = ArrayDeque<Pair<BluetoothGattService, BluetoothGattCharacteristic>>()
                var currentItem: Pair<BluetoothGattService, BluetoothGattCharacteristic>? = null

                fun finish(statusMsg: String) {
                    finalStatus = statusMsg
                    runCatching {
                        gattRef?.disconnect()
                        gattRef?.close()
                    }
                    gattRef = null
                    if (cont.isActive) {
                        cont.resume(buildSnapshot(statusMsg))
                    }
                }

                fun readNext(gatt: BluetoothGatt) {
                    while (readQueue.isNotEmpty()) {
                        val next = readQueue.removeFirst()
                        currentItem = next
                        val initiated = runCatching { gatt.readCharacteristic(next.second) }
                            .getOrDefault(false)
                        if (initiated) {
                            return
                        } else {
                            charErrors[charKey(next.first, next.second)] = "系统未允许读取"
                        }
                    }
                    currentItem = null
                    finish("扫描完成")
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
                            connected = true
                            if (!gatt.discoverServices()) {
                                finish("服务发现启动失败")
                            }
                        } else if (newState == BluetoothProfile.STATE_DISCONNECTED ||
                            status != BluetoothGatt.GATT_SUCCESS
                        ) {
                            val msg = if (connected && discoveredServices.isNotEmpty()) {
                                "读取中途断开（已保留已获取数据，状态码 $status）"
                            } else {
                                "BLE 连接失败（GATT 状态码 $status，设备可能休眠或仅支持经典蓝牙）"
                            }
                            finish(msg)
                        }
                    }

                    override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                        if (status != BluetoothGatt.GATT_SUCCESS) {
                            finish("服务发现失败（状态码 $status）")
                            return
                        }
                        discoveredServices.clear()
                        discoveredServices.addAll(gatt.services.orEmpty())

                        // Prioritize Battery, Device Info, Generic Access, and vendor services
                        val prioritized = discoveredServices.sortedBy { svc ->
                            when (KnownGattUuids.extractShortUuid16(svc.uuid.toString())) {
                                "180F" -> 0
                                "180A" -> 1
                                "1800" -> 2
                                null -> 3 // Vendor custom services
                                else -> 4
                            }
                        }

                        var queued = 0
                        for (svc in prioritized) {
                            for (ch in svc.characteristics.orEmpty()) {
                                val readable =
                                    (ch.properties and BluetoothGattCharacteristic.PROPERTY_READ) != 0
                                if (readable) {
                                    if (queued < maxReadableChars) {
                                        readQueue.addLast(svc to ch)
                                        queued++
                                    } else {
                                        charErrors[charKey(svc, ch)] = "超出单次自动读取上限"
                                    }
                                }
                            }
                        }

                        if (readQueue.isEmpty()) {
                            finish("扫描完成（无可读特征值）")
                        } else {
                            readNext(gatt)
                        }
                    }

                    private fun handleReadResult(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray?,
                        status: Int
                    ) {
                        val item = currentItem
                        val key = if (item != null && item.second.uuid == characteristic.uuid) {
                            charKey(item.first, item.second)
                        } else {
                            discoveredServices.firstNotNullOfOrNull { svc ->
                                svc.characteristics.orEmpty()
                                    .firstOrNull { it.uuid == characteristic.uuid && it.instanceId == characteristic.instanceId }
                                    ?.let { charKey(svc, it) }
                            }
                        }

                        if (key != null) {
                            if (status == BluetoothGatt.GATT_SUCCESS) {
                                charValues[key] = value ?: ByteArray(0)
                            } else {
                                charErrors[key] = "读取失败 (GATT $status)"
                            }
                        }
                        readNext(gatt)
                    }

                    @Suppress("DEPRECATION")
                    @Deprecated("Deprecated in API 33")
                    override fun onCharacteristicRead(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        status: Int
                    ) {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                            handleReadResult(gatt, characteristic, characteristic.value, status)
                        }
                    }

                    override fun onCharacteristicRead(
                        gatt: BluetoothGatt,
                        characteristic: BluetoothGattCharacteristic,
                        value: ByteArray,
                        status: Int
                    ) {
                        handleReadResult(gatt, characteristic, value, status)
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
                    finish("无法建立 BLE GATT 连接")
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

        completedResult ?: buildSnapshot(
            if (discoveredServices.isNotEmpty()) {
                "读取超时（已保留已发现的 ${discoveredServices.size} 个服务）"
            } else {
                finalStatus
            }
        )
    }

    /**
     * Reads the current Wi-Fi link frequency in MHz (e.g. 2437 for 2.4GHz, 5180 for 5GHz)
     * without requesting runtime location permissions. Returns null if unavailable.
     */
    fun getWifiFrequencyMhz(): Int? {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cm != null) {
                val activeNetwork = cm.activeNetwork
                val caps = activeNetwork?.let { cm.getNetworkCapabilities(it) }
                val wifiInfo = caps?.transportInfo as? WifiInfo
                val freq = wifiInfo?.frequency ?: -1
                if (freq > 0) return@runCatching freq
            }
            @Suppress("DEPRECATION")
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            @Suppress("DEPRECATION")
            val legacyFreq = wm?.connectionInfo?.frequency ?: -1
            legacyFreq.takeIf { it > 0 }
        }.getOrNull()
    }

    /**
     * Continuously samples BLE RSSI (dBm) and round-trip latency (ms) via `readRemoteRssi()`
     * until the returned Flow is cancelled.
     */
    @SuppressLint("MissingPermission")
    fun observeBleLinkQuality(
        address: String,
        intervalMs: Long = 500L
    ): Flow<BleLinkSample> = callbackFlow {
        if (!hasBluetoothPermission() || !isBluetoothEnabled()) {
            trySend(
                BleLinkSample(
                    timestampMillis = System.currentTimeMillis(),
                    rssiDbm = null,
                    rttMs = null,
                    isConnected = false,
                    statusText = "缺少蓝牙权限或蓝牙未开启"
                )
            )
            close()
            return@callbackFlow
        }

        val device = runCatching { bluetoothAdapter?.getRemoteDevice(address) }.getOrNull()
        if (device == null) {
            trySend(
                BleLinkSample(
                    timestampMillis = System.currentTimeMillis(),
                    rssiDbm = null,
                    rttMs = null,
                    isConnected = false,
                    statusText = "无法获取目标设备"
                )
            )
            close()
            return@callbackFlow
        }

        var gattRef: BluetoothGatt? = null
        val isConnected = java.util.concurrent.atomic.AtomicBoolean(false)
        val inFlight = java.util.concurrent.atomic.AtomicBoolean(false)
        val reqSentAtMs = java.util.concurrent.atomic.AtomicLong(0L)

        val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(
                gatt: BluetoothGatt,
                status: Int,
                newState: Int
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS &&
                    newState == BluetoothProfile.STATE_CONNECTED
                ) {
                    isConnected.set(true)
                    inFlight.set(false)
                    trySend(
                        BleLinkSample(
                            timestampMillis = System.currentTimeMillis(),
                            rssiDbm = null,
                            rttMs = null,
                            isConnected = true,
                            statusText = "BLE 已连接，正在持续采样 RSSI / RTT..."
                        )
                    )
                } else if (newState == BluetoothProfile.STATE_DISCONNECTED ||
                    status != BluetoothGatt.GATT_SUCCESS
                ) {
                    isConnected.set(false)
                    inFlight.set(false)
                    trySend(
                        BleLinkSample(
                            timestampMillis = System.currentTimeMillis(),
                            rssiDbm = null,
                            rttMs = null,
                            isConnected = false,
                            statusText = "BLE 链路断开（状态码 $status）"
                        )
                    )
                }
            }

            override fun onReadRemoteRssi(gatt: BluetoothGatt, rssi: Int, status: Int) {
                val nowElapsed = SystemClock.elapsedRealtime()
                val sent = reqSentAtMs.get()
                val rtt = if (sent > 0L) (nowElapsed - sent).coerceAtLeast(1L) else null
                inFlight.set(false)
                if (status == BluetoothGatt.GATT_SUCCESS) {
                    trySend(
                        BleLinkSample(
                            timestampMillis = System.currentTimeMillis(),
                            rssiDbm = rssi,
                            rttMs = rtt,
                            isConnected = true,
                            statusText = "采样正常"
                        )
                    )
                } else {
                    trySend(
                        BleLinkSample(
                            timestampMillis = System.currentTimeMillis(),
                            rssiDbm = null,
                            rttMs = rtt,
                            isConnected = isConnected.get(),
                            statusText = "RSSI 读取失败 (GATT $status)"
                        )
                    )
                }
            }
        }

        trySend(
            BleLinkSample(
                timestampMillis = System.currentTimeMillis(),
                rssiDbm = null,
                rttMs = null,
                isConnected = false,
                statusText = "正在连接 BLE 链路（请晃动鼠标保持唤醒）..."
            )
        )

        gattRef = runCatching {
            device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()

        if (gattRef == null) {
            trySend(
                BleLinkSample(
                    timestampMillis = System.currentTimeMillis(),
                    rssiDbm = null,
                    rttMs = null,
                    isConnected = false,
                    statusText = "无法发起 BLE GATT 连接"
                )
            )
            close()
            return@callbackFlow
        }

        val poller = launch(Dispatchers.IO) {
            while (isActive) {
                delay(intervalMs)
                val gatt = gattRef ?: break
                if (!isConnected.get()) continue
                val elapsedSinceSent = SystemClock.elapsedRealtime() - reqSentAtMs.get()
                if (inFlight.get() && elapsedSinceSent < 3_000L) continue
                inFlight.set(true)
                reqSentAtMs.set(SystemClock.elapsedRealtime())
                val ok = runCatching { gatt.readRemoteRssi() }.getOrDefault(false)
                if (!ok) {
                    inFlight.set(false)
                }
            }
        }

        awaitClose {
            poller.cancel()
            runCatching {
                gattRef?.disconnect()
                gattRef?.close()
            }
            gattRef = null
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
