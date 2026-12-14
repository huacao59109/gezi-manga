package eu.kanade.tachiyomi.ui.reader.remote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.hardware.input.InputManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.UUID

/** One foreground reading session. All callbacks and teardown run on the main thread. */
@SuppressLint("MissingPermission") // ReaderActivity requests the runtime permissions before starting.
internal class HohemRemote(
    private val context: Context,
    private val onStatus: (Boolean) -> Unit,
    private val onPacket: (ByteArray, Long) -> Unit,
    private val onReset: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())
    private var scanner: BluetoothLeScanner? = null
    private var gatt: BluetoothGatt? = null
    private var subscribed = false
    private val scope = CoroutineScope(Dispatchers.Main)
    private val modes = mutableMapOf<BluetoothGatt, HohemKeyMode>()
    private var setup: Job? = null
    val address get() = gatt?.device?.address
    val deviceName get() = runCatching { gatt?.device?.name }.getOrNull()

    fun switchPanel(frame: ByteArray): Boolean {
        val client = gatt ?: return false
        val queued = subscribed && write(client, frame)
        Log.d("HohemQ", "Panel toggle queued=$queued")
        return queued
    }

    private var retries = 0
    private val timeout = Runnable {
        Log.w("HohemQ", if (scanner != null) "Scan timeout" else "GATT setup timeout")
        failed()
    }
    private val retry = Runnable { discover() }
    private val inputs = context.getSystemService(InputManager::class.java)
    private var running = false
    private val inputListener = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) {
            // The reader may already be scanning or have timed out when HID connects.
            if (!running || gatt != null || !inputs?.getInputDevice(id)?.name.isHohemQ()) return
            clearConnection()
            retries = 0
            discover()
        }

        override fun onInputDeviceChanged(id: Int) = Unit
        override fun onInputDeviceRemoved(id: Int) = Unit
    }

    fun start() {
        if (running) return
        running = true
        inputs?.registerInputDeviceListener(inputListener, handler)
        discover()
    }

    private fun discover() = withBluetooth {
        if (!running) return@withBluetooth
        val manager = context.getSystemService(BluetoothManager::class.java)
        val adapter = manager?.adapter
        if (adapter == null || !adapter.isEnabled) {
            onStatus(false)
            return@withBluetooth
        }
        val connected = manager.getConnectedDevices(BluetoothProfile.GATT)
        val names = inputs?.let { inputManager ->
            inputManager.inputDeviceIds.asSequence().mapNotNull { inputManager.getInputDevice(it)?.name }.toSet()
        }.orEmpty()
        val device = selectHohem(connected, adapter.bondedDevices, names, retries > 0) { it.name }
        if (device != null) {
            val gattConnected = device in connected
            val hidConnected = device.name in names
            Log.d("HohemQ", "Direct connect, GATT=$gattConnected, HID=$hidConnected")
            connect(device, if (gattConnected || hidConnected) 10_000 else 4_000)
        } else {
            Log.d("HohemQ", "Scanning for Q")
            handler.postDelayed(timeout, 12_000)
            val ble = adapter.bluetoothLeScanner ?: return@withBluetooth failed()
            scanner = ble
            ble.startScan(scan)
        }
    }

    fun stop() {
        running = false
        inputs?.unregisterInputDeviceListener(inputListener)
        clearConnection()
    }

    private fun clearConnection() {
        handler.removeCallbacks(timeout)
        handler.removeCallbacks(retry)
        stopScan()
        val previous = gatt
        gatt = null
        subscribed = false
        onReset()
        // Do not disable the peripheral's CCCD for other clients such as nRF Connect.
        setup?.cancel()
        setup = null
        if (previous != null) {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    modes[previous]?.setReading(false)
                } finally {
                    modes.remove(previous)
                    runCatching { previous.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_BALANCED) }
                    runCatching { previous.close() }
                }
            }
        }
    }

    private fun failed() {
        clearConnection()
        if (!running) return
        if (retries++ == 0) handler.postDelayed(retry, 1_500) else onStatus(false)
    }

    private inline fun withBluetooth(block: () -> Unit) {
        try {
            block()
        } catch (_: SecurityException) {
            stop()
            onStatus(false)
        } catch (_: IllegalStateException) {
            // The adapter can be switched off while discovery is in progress.
            failed()
        }
    }

    private val scan = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) = withBluetooth {
            if (scanner != null && (result.scanRecord?.deviceName.isHohemQ() || result.device.name.isHohemQ())) {
                connect(result.device)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            if (scanner != null) failed()
        }
    }

    private fun stopScan() {
        val previous = scanner
        scanner = null
        runCatching { previous?.stopScan(scan) }
    }

    @Suppress("DEPRECATION")
    private fun connect(device: BluetoothDevice, timeoutMs: Long = 10_000) {
        stopScan()
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, timeoutMs)
        gatt = device.connectGatt(
            context, false, callback, BluetoothDevice.TRANSPORT_LE, BluetoothDevice.PHY_LE_1M_MASK, handler,
        )
        if (gatt == null) failed()
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(client: BluetoothGatt, status: Int, newState: Int) = withBluetooth {
            if (client !== gatt) return@withBluetooth
            Log.d("HohemQ", "GATT state=$newState status=$status")
            if (status != BluetoothGatt.GATT_SUCCESS || newState == BluetoothProfile.STATE_DISCONNECTED) {
                failed()
            } else if (newState == BluetoothProfile.STATE_CONNECTED && !client.discoverServices()) {
                failed()
            }
        }

        override fun onServicesDiscovered(client: BluetoothGatt, status: Int) = withBluetooth {
            if (client !== gatt) return@withBluetooth
            val events = client.getService(SERVICE)?.getCharacteristic(EVENTS)
            val cccd = events?.getDescriptor(CCCD)
            Log.d("HohemQ", "Services status=$status, notification descriptor=${cccd != null}")
            if (status != BluetoothGatt.GATT_SUCCESS || events == null || cccd == null ||
                !client.setCharacteristicNotification(events, true) || !subscribe(client, cccd)
            ) {
                failed()
            }
        }

        override fun onDescriptorWrite(client: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (client !== gatt || descriptor.uuid != CCCD || descriptor.characteristic.uuid != EVENTS) return
            if (status != BluetoothGatt.GATT_SUCCESS) return failed()
            handler.removeCallbacks(timeout)
            retries = 0
            subscribed = true
            // Ask for a short connection interval only during foreground reading.
            runCatching { client.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH) }
            val keys = HohemKeyMode { write(client, it) }
            modes[client] = keys
            setup = scope.launch {
                val reading = keys.setReading(true)
                if (client !== gatt) return@launch
                Log.d("HohemQ", "Subscribed, reading mode=$reading")
                onStatus(true)
            }
        }

        override fun onCharacteristicWrite(
            client: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            status: Int,
        ) {
            if (characteristic.uuid != CONTROL) return
            modes[client]?.written(status == BluetoothGatt.GATT_SUCCESS)
            if (status != BluetoothGatt.GATT_SUCCESS) Log.w("HohemQ", "GATT write status=$status")
        }

        @Deprecated("Legacy Android BLE callback")
        override fun onCharacteristicChanged(client: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            onCharacteristicChanged(client, characteristic, data)
        }

        override fun onCharacteristicChanged(
            client: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            if (client === gatt && subscribed && characteristic.uuid == EVENTS) {
                onPacket(value, SystemClock.elapsedRealtime())
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun write(client: BluetoothGatt, frame: ByteArray): Boolean = runCatching {
        val tx = client.getService(SERVICE)?.getCharacteristic(CONTROL) ?: return false
        val type = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        if (Build.VERSION.SDK_INT >= 33) {
            client.writeCharacteristic(tx, frame, type) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            tx.writeType = type
            tx.value = frame
            client.writeCharacteristic(tx)
        }
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun subscribe(client: BluetoothGatt, descriptor: BluetoothGattDescriptor): Boolean {
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        return if (Build.VERSION.SDK_INT >= 33) {
            client.writeDescriptor(descriptor, value) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            descriptor.value = value
            client.writeDescriptor(descriptor)
        }
    }

    companion object {
        val permissions = if (Build.VERSION.SDK_INT >= 31) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

        private val SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb")
        private val CONTROL = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb")
        private val EVENTS = UUID.fromString("0000ffe2-0000-1000-8000-00805f9b34fb")
        private val CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
