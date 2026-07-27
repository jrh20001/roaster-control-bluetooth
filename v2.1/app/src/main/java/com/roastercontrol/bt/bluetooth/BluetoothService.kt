package com.roastercontrol.bt.bluetooth

import android.bluetooth.*
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.roastercontrol.bt.data.ParseResult
import com.roastercontrol.bt.data.RoasterRawFrame
import com.roastercontrol.bt.data.XreadFrame
import com.roastercontrol.bt.data.parseBleLine
import java.nio.charset.StandardCharsets
import java.util.*

/**
 * BLE connection manager for RoastLink CORE.
 *
 * Uses Nordic UART Service (NUS) for bi-directional JSON/comma control.
 * - Service:          6e400001-b5a3-f393-e0a9-e50e24dcca9e
 * - RX (write cmds):  6e400002-b5a3-f393-e0a9-e50e24dcca9e
 * - TX (notify data): 6e400003-b5a3-f393-e0a9-e50e24dcca9e
 *
 * CRITICAL: Writes must use write-with-response.
 * The ESP32 ignores write-without-response.
 */
class BluetoothService(private val context: Context) {

    companion object {
        private const val TAG = "BleService"

        val NUS_SERVICE_UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_RX_CHAR_UUID = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        val NUS_TX_CHAR_UUID = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val CCC_DESCRIPTOR_UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private val bluetoothManager: BluetoothManager? =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    val bluetoothAdapter: BluetoothAdapter? get() = bluetoothManager?.adapter

    private var bluetoothGatt: BluetoothGatt? = null
    private var nusRxChar: BluetoothGattCharacteristic? = null
    private var nusTxChar: BluetoothGattCharacteristic? = null
    private var scanCallback: ScanCallback? = null
    private var pendingDevice: BluetoothDevice? = null

    // Receive buffer for fragmented BLE notifications
    private val receiveBuffer = StringBuilder()
    private val bufferLock = Any()

    // Write queue to serialize BLE writes (prevents char.value overwrites)
    private val writeQueue = LinkedList<ByteArray>()
    private var writeInProgress = false
    private val writeLock = Any()
    // Callback interfaces
    var onConnected: ((deviceName: String) -> Unit)? = null
    var onDisconnected: (() -> Unit)? = null
    var onFrame: ((frame: RoasterRawFrame) -> Unit)? = null
    var onXread: ((frame: XreadFrame) -> Unit)? = null
    var onError: ((message: String) -> Unit)? = null
    var onConnectionReady: (() -> Unit)? = null

    val isAvailable: Boolean get() = bluetoothAdapter != null
    val isConnected: Boolean get() = bluetoothGatt != null

    /**
     * The single GATT callback for this service.
     */
    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            Log.i(TAG, "onConnectionStateChange: state=$newState status=$status device=${gatt.device.address}")
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                Log.i(TAG, "Connected to ${gatt.device.name}")
                bluetoothGatt = gatt
                synchronized(bufferLock) { receiveBuffer.clear() }

                if (gatt.device.bondState == BluetoothDevice.BOND_BONDED) {
                    gatt.discoverServices()
                } else {
                    Log.i(TAG, "Creating bond with ${gatt.device.address}")
                    bondingInProgress = true
                    @Suppress("DEPRECATION")
                    gatt.device.createBond()
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                if (bondingInProgress) {
                    Log.i(TAG, "Disconnected during bonding — waiting for bond to complete")
                } else {
                    Log.i(TAG, "Unexpected disconnect")
                    cleanupGatt()
                    onDisconnected?.invoke()
                }
                bondingInProgress = false
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                onError?.invoke("Service discovery failed (status=$status)")
                return
            }
            val nus = gatt.getService(NUS_SERVICE_UUID)
            if (nus == null) {
                onError?.invoke("NUS service not found on device")
                return
            }
            nusRxChar = nus.getCharacteristic(NUS_RX_CHAR_UUID)
            nusTxChar = nus.getCharacteristic(NUS_TX_CHAR_UUID)

            if (nusRxChar == null || nusTxChar == null) {
                onError?.invoke("NUS characteristics not found")
                return
            }

            gatt.setCharacteristicNotification(nusTxChar, true)
            val cccd = nusTxChar!!.getDescriptor(CCC_DESCRIPTOR_UUID)
            if (cccd != null) {
                cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(cccd)
            }

            // Request larger MTU so XREAD (107 bytes) fits in one notification
            gatt.requestMtu(512)

            onConnected?.invoke(gatt.device.name ?: gatt.device.address)
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "MTU negotiated: $mtu (status=$status)")
            // Fire connection ready after MTU is negotiated
            onConnectionReady?.invoke()
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic
        ) {
            if (characteristic.uuid != NUS_TX_CHAR_UUID) return
            val data = characteristic.value ?: return
            val chunk = String(data, StandardCharsets.UTF_8)
            if (chunk.isEmpty()) return

            // Buffer partial notifications and extract complete lines
            val lines: List<String>
            synchronized(bufferLock) {
                receiveBuffer.append(chunk)
                val full = receiveBuffer.toString()
                val parts = full.split("(?<=\n)".toRegex())
                if (parts.size <= 1) return  // no complete line yet
                // All but the last part are complete lines
                lines = parts.dropLast(1).map { it.trim() }
                // Keep the last (incomplete) part in the buffer
                receiveBuffer.clear()
                receiveBuffer.append(parts.last())
            }

            for (text in lines) {
                if (text.isEmpty()) continue
                Log.i(TAG, "INCOMING: $text")
                when (val result = parseBleLine(text)) {
                    is ParseResult.Data -> onFrame?.invoke(result.frame)
                    is ParseResult.Xread -> onXread?.invoke(result.frame)
                    is ParseResult.Comment -> Log.d(TAG, "Comment: $text")
                    is ParseResult.Invalid -> Log.w(TAG, "Invalid: $text")
                }
            }
        }

        override fun onCharacteristicWrite(
            gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int
        ) {
            Log.d(TAG, "Characteristic write status=$status")
            synchronized(writeLock) {
                writeInProgress = false
            }
            processWriteQueue()
        }

        override fun onDescriptorWrite(
            gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int
        ) {
            Log.d(TAG, "Descriptor ${descriptor.uuid} write status=$status")
        }
    }

    fun connect(device: BluetoothDevice) {
        stopScan()
        unregisterBondReceiver()
        pendingDevice = device
        registerBondReceiver()
        Log.i(TAG, "Connecting to ${device.address}...")
        device.connectGatt(context, true, gattCallback)
    }

    fun sendCommand(command: String) {
        enqueueWrite(command.toByteArray(StandardCharsets.UTF_8))
    }

    fun sendReadCommand() {
        enqueueWrite("READ\n".toByteArray(StandardCharsets.UTF_8))
    }

    fun sendXreadCommand() {
        enqueueWrite("XREAD\n".toByteArray(StandardCharsets.UTF_8))
    }

    fun sendJsonCommand(type: String, value: Int) {
        sendCommand("""{"command": "$type", "data": $value}""")
    }

    fun sendTc4Command(cmd: String) {
        sendCommand(cmd)
    }

    /** Enqueue a payload for serialized BLE write */
    private fun enqueueWrite(payload: ByteArray) {
        synchronized(writeLock) {
            writeQueue.add(payload)
        }
        processWriteQueue()
    }

    /** Write next queued payload if nothing in progress */
    private fun processWriteQueue() {
        val char = nusRxChar ?: return
        val gatt = bluetoothGatt ?: return

        val payload: ByteArray
        synchronized(writeLock) {
            if (writeInProgress || writeQueue.isEmpty()) return
            writeInProgress = true
            payload = writeQueue.removeFirst()
        }

        val text = String(payload, StandardCharsets.UTF_8).trim()
        Log.i(TAG, "Sending: $text (${payload.size}B)")

        val isRead = text in listOf("READ", "XREAD")
        @Suppress("DEPRECATION")
        char.writeType = if (isRead) {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        }
        @Suppress("DEPRECATION")
        char.value = payload
        @Suppress("DEPRECATION")
        gatt.writeCharacteristic(char)
    }

    fun startScan(
        onDeviceFound: (name: String, address: String) -> Unit,
        onScanFinished: () -> Unit
    ) {
        stopScan()
        val adapter = bluetoothAdapter ?: run {
            onError?.invoke("Bluetooth adapter not available")
            onScanFinished()
            return
        }
        val scanner = adapter.bluetoothLeScanner ?: run {
            onError?.invoke("Bluetooth LE scanner not available (is Bluetooth on?)")
            onScanFinished()
            return
        }

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
            .setMatchMode(ScanSettings.MATCH_MODE_AGGRESSIVE)
            .setPhy(BluetoothDevice.PHY_LE_1M)
            .build()

        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val name = dev.name ?: "Unknown Device"
                Log.d(TAG, "Found: $name [${dev.address}] RSSI=${result.rssi}")
                onDeviceFound(name, dev.address)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                for (result in results) {
                    val dev = result.device ?: continue
                    val name = dev.name ?: "Unknown Device"
                    onDeviceFound(name, dev.address)
                }
            }

            override fun onScanFailed(errorCode: Int) {
                val msg = when (errorCode) {
                    ScanCallback.SCAN_FAILED_ALREADY_STARTED -> "already started"
                    ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED -> "app registration failed"
                    ScanCallback.SCAN_FAILED_INTERNAL_ERROR -> "internal error"
                    ScanCallback.SCAN_FAILED_FEATURE_UNSUPPORTED -> "BLE scan unsupported"
                    else -> "unknown ($errorCode)"
                }
                Log.w(TAG, "Scan failed: $msg")
                onError?.invoke("Scan failed: $msg")
                onScanFinished()
            }
        }
        scanCallback = callback
        scanner.startScan(emptyList(), settings, callback)

        @Suppress("DEPRECATION")
        val legacyCb = BluetoothAdapter.LeScanCallback { device, rssi, _ ->
            val name = device.name ?: "Unknown Device"
            Log.d(TAG, "[Legacy] Found: $name [${device.address}] RSSI=$rssi")
            onDeviceFound(name, device.address)
        }
        legacyScanCallback = legacyCb
        adapter.startLeScan(legacyCb)

        Handler(Looper.getMainLooper()).postDelayed({
            stopScan()
            onScanFinished()
        }, 15_000L)
    }

    fun stopScan() {
        val adapter = bluetoothAdapter ?: return
        val scanner = adapter.bluetoothLeScanner ?: return
        scanCallback?.let { scanner.stopScan(it) }
        @Suppress("DEPRECATION")
        adapter.stopLeScan(legacyScanCallback)
        scanCallback = null
    }

    private var legacyScanCallback: BluetoothAdapter.LeScanCallback? = null
    private var bondingInProgress = false
    private var bondReceiver: BroadcastReceiver? = null

    private fun registerBondReceiver() {
        unregisterBondReceiver()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.action != BluetoothDevice.ACTION_BOND_STATE_CHANGED) return
                val device = intent.getParcelableExtra<BluetoothDevice>(BluetoothDevice.EXTRA_DEVICE) ?: return
                val bondState = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.ERROR)
                val prevState = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.ERROR)

                if (bondState == BluetoothDevice.BOND_BONDED) {
                    Log.i(TAG, "Bond completed with ${device.address}")
                    unregisterBondReceiver()
                    pendingDevice?.let {
                        Log.i(TAG, "Reconnecting to bonded device...")
                        it.connectGatt(context, false, gattCallback)
                    }
                } else if (bondState == BluetoothDevice.BOND_NONE && prevState == BluetoothDevice.BOND_BONDING) {
                    Log.w(TAG, "Bonding failed with ${device.address}")
                    unregisterBondReceiver()
                    onError?.invoke("Pairing failed — try unpair and connect again")
                    onDisconnected?.invoke()
                }
            }
        }
        bondReceiver = receiver
        context.registerReceiver(receiver, IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED))
    }

    private fun unregisterBondReceiver() {
        try { bondReceiver?.let { context.unregisterReceiver(it) } } catch (_: Exception) {}
        bondReceiver = null
    }

    fun disconnect() {
        stopScan()
        unregisterBondReceiver()
        pendingDevice = null
        cleanupGatt()
    }

    private fun cleanupGatt() {
        try { bluetoothGatt?.close() } catch (_: Exception) {}
        bluetoothGatt = null
        nusRxChar = null
        nusTxChar = null
        synchronized(bufferLock) { receiveBuffer.clear() }
    }
}