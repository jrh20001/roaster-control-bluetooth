package com.roastercontrol.bt

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.Entry
import com.github.mikephil.charting.data.LineData
import com.github.mikephil.charting.data.LineDataSet
import com.roastercontrol.bt.bluetooth.BluetoothService
import com.roastercontrol.bt.data.RoastExporter
import com.roastercontrol.bt.data.RoastLogger
import com.roastercontrol.bt.data.RoasterRawFrame
import com.roastercontrol.bt.data.XreadFrame
import com.roastercontrol.bt.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    private val bluetoothService by lazy { BluetoothService(this) }
    private val logger = RoastLogger()
    private val exporter by lazy { RoastExporter(this) }

    private var fanValue = 0
    private var heaterValue = 0
    private var isCoolMode = false

    // Chart buffers
    private val timeBuffer = mutableListOf<Float>()
    private val chamberBuffer = mutableListOf<Float>()     // BT or ET — chamber temp
    private val ambientBuffer = mutableListOf<Float>()     // AT — ambient temp
    private val heaterTempBuffer = mutableListOf<Float>()  // TH2 — heater temp  C
    private val rorBuffer = mutableListOf<Float>()         // Rate of Rise  C/min
    private val fanHistory = mutableListOf<Entry>()
    private val heaterHistory = mutableListOf<Entry>()
    private var startTimeOffset = 0L
    private var pollHandler: android.os.Handler? = null
    private var pollRunnable: Runnable? = null

    private var useXread = false
    private var rorEma = 0f  // EMA state for Rate of Rise

    private fun resetPlots() {
        timeBuffer.clear(); chamberBuffer.clear()
        ambientBuffer.clear(); heaterTempBuffer.clear(); rorBuffer.clear()
        rorEma = 0f
        fanHistory.clear(); heaterHistory.clear()
        startTimeOffset = 0L; useXread = false
        binding.tempChart.data = null; binding.tempChart.fitScreen()
        binding.controlChart.data = null; binding.controlChart.fitScreen()
    }

    private val deviceList = mutableListOf<BleDeviceItem>()
    private var deviceAdapter: DeviceListAdapter? = null

    data class BleDeviceItem(val name: String, val address: String)

    private val requestBlePermissions = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> setupBleCallbacks() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupCharts()
        setupUI()
        checkPermissions()
    }

    private fun checkPermissions() {
        val perms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        if (perms.all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }) {
            setupBleCallbacks()
        } else {
            requestBlePermissions.launch(perms)
        }
    }

    private fun setupBleCallbacks() {
        bluetoothService.onConnected = { name ->
            runOnUiThread {
                binding.connectionStatus.text = "Connected to $name"
                binding.connectionStatus.setTextColor(Color.rgb(76, 175, 80))
            }
        }
        bluetoothService.onDisconnected = {
            runOnUiThread {
                binding.connectionStatus.text = "Disconnected"
                binding.connectionStatus.setTextColor(Color.rgb(154, 164, 191))
            }
        }
        bluetoothService.onFrame = { frame -> runOnUiThread { onLegacyFrame(frame) } }
        bluetoothService.onXread = { xread -> runOnUiThread { onXreadFrame(xread) } }
        bluetoothService.onError = { msg ->
            runOnUiThread {
                binding.connectionStatus.text = msg
                binding.connectionStatus.setTextColor(Color.rgb(244, 67, 54))
            }
        }
        bluetoothService.onConnectionReady = { runOnUiThread { startDataPolling() } }
        binding.connectionStatus.text = "Ready  tap Bluetooth Settings"
    }

    private fun setupUI() {
        binding.fanUp.setOnClickListener { adjustFan(+1) }
        binding.fanDown.setOnClickListener { adjustFan(-1) }
        binding.heaterUp.setOnClickListener { adjustHeater(+1) }
        binding.heaterDown.setOnClickListener { adjustHeater(-1) }
        binding.modeToggle.setOnClickListener { toggleMode() }
        binding.startStopBtn.setOnClickListener { toggleLogging() }
        binding.settingsBtn.setOnClickListener { showDeviceDialog() }
        binding.closeDialogBtn.setOnClickListener { hideDeviceDialog() }
        binding.scanBtn.setOnClickListener { startDeviceScan() }
        binding.connectMacBtn.setOnClickListener {
            val mac = binding.macInput.text.toString().trim()
            if (mac.length >= 12) {
                val clean = mac.replace("[^0-9a-fA-F]".toRegex(), "").uppercase()
                if (clean.length == 12) {
                    connectToDevice(BleDeviceItem("RoastLink_CORE", clean.chunked(2).joinToString(":")))
                    hideDeviceDialog()
                } else {
                    binding.scanStatus.text = "Enter a 12-char MAC (e.g. 1C:DB:D4:74:5E:9D)"
                }
            } else {
                binding.scanStatus.text = "Enter a MAC address first"
            }
        }
        deviceAdapter = DeviceListAdapter(deviceList) { device -> connectToDevice(device); hideDeviceDialog() }
        binding.deviceList.layoutManager = LinearLayoutManager(this)
        binding.deviceList.adapter = deviceAdapter
    }

    private fun setupCharts() {
        binding.tempChart.apply {
            setBackgroundColor(Color.rgb(7, 10, 18))
            description.isEnabled = false; legend.textColor = Color.WHITE; setTouchEnabled(false)
            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM; textColor = Color.rgb(154, 164, 191)
                setDrawGridLines(true); gridColor = Color.rgb(31, 38, 66); axisMinimum = 0f
            }
            axisLeft.apply {
                textColor = Color.rgb(154, 164, 191); setDrawGridLines(true)
                gridColor = Color.rgb(31, 38, 66); axisMinimum = -10f
            }
            axisRight.isEnabled = false
        }
        binding.controlChart.apply {
            setBackgroundColor(Color.rgb(7, 10, 18))
            description.isEnabled = false; legend.textColor = Color.WHITE; setTouchEnabled(false)
            xAxis.apply {
                position = XAxis.XAxisPosition.BOTTOM; textColor = Color.rgb(154, 164, 191)
                setDrawGridLines(true); gridColor = Color.rgb(31, 38, 66); axisMinimum = 0f
            }
            axisLeft.apply {
                textColor = Color.rgb(154, 164, 191); setDrawGridLines(true)
                gridColor = Color.rgb(31, 38, 66); axisMinimum = 0f; axisMaximum = 10f
            }
            axisRight.isEnabled = false
        }
    }

    private fun adjustFan(delta: Int) {
        if (isCoolMode) return
        fanValue = (fanValue + delta).coerceIn(0, 10)
        binding.fanValue.text = fanValue.toString()
        bluetoothService.sendCommand("OT2;${fanValue * 10}\n")
    }

    private fun adjustHeater(delta: Int) {
        if (isCoolMode) return
        heaterValue = (heaterValue + delta).coerceIn(0, 10)
        binding.heaterValue.text = heaterValue.toString()
        bluetoothService.sendCommand("OT1;${heaterValue * 10}\n")
    }

    private fun toggleMode() {
        isCoolMode = !isCoolMode
        if (isCoolMode) {
            fanValue = 10; heaterValue = 0
            binding.fanValue.text = "10"; binding.heaterValue.text = "0"
            binding.modeDisplay.text = "COOL"; binding.modeDisplay.setTextColor(Color.rgb(100, 181, 246))
        } else {
            fanValue = 0; heaterValue = 0
            binding.fanValue.text = "0"; binding.heaterValue.text = "0"
            binding.modeDisplay.text = "RUN"; binding.modeDisplay.setTextColor(Color.rgb(255, 82, 82))
        }
        bluetoothService.sendCommand("OT2;${fanValue * 10}\n")
        bluetoothService.sendCommand("OT1;${heaterValue * 10}\n")
        binding.fanUp.isEnabled = !isCoolMode; binding.fanDown.isEnabled = !isCoolMode
        binding.heaterUp.isEnabled = !isCoolMode; binding.heaterDown.isEnabled = !isCoolMode
    }

    private fun toggleLogging() {
        if (logger.isLogging) {
            val data = logger.stop()
            binding.startStopBtn.text = "START LOGGING"
            binding.startStopBtn.setBackgroundColor(Color.rgb(76, 175, 80))
            if (data.isEmpty()) { showMessage("No data logged."); return }
            val result = exporter.export(
                data = data,
                beanType = binding.beanTypeInput.text.toString(),
                batchSize = binding.batchSizeInput.text.toString().toIntOrNull() ?: 0,
                chartBitmap = binding.tempChart.chartBitmap
            )
            showMessage("Saved to Downloads/RoasterLogs/ (${
                listOfNotNull(result.csvPath?.let { "CSV" }, result.pngPath?.let { "PNG" }).joinToString(", ")
            })")
        } else {
            resetPlots(); startTimeOffset = 0L
            logger.start(binding.beanTypeInput.text.toString(), binding.batchSizeInput.text.toString().toIntOrNull() ?: 0)
            binding.startStopBtn.text = "STOP LOGGING"
            binding.startStopBtn.setBackgroundColor(Color.rgb(255, 82, 82))
            showMessage("")
        }
    }

    private fun onLegacyFrame(frame: RoasterRawFrame) {
        val c = frame.toCelsius()
        if (!useXread) appendDataPoint(c.ambientTemp, c.envTemp, c.envTemp)
    }

    private fun onXreadFrame(xread: XreadFrame) {
        useXread = true
        val toC = { v: Float? -> if (v != null && xread.unit == 'F') (v - 32f) * 5f / 9f else v }
        appendDataPoint(toC(xread.at) ?: 0f, toC(xread.bt) ?: toC(xread.et) ?: 0f, toC(xread.th2) ?: toC(xread.et) ?: 0f)
        if (logger.isLogging) logger.logXread(xread, fanValue, heaterValue, if (isCoolMode) "cool" else "run")
    }

    private fun appendDataPoint(ambientC: Float, chamberC: Float, heaterC: Float) {
        if (startTimeOffset == 0L) startTimeOffset = System.currentTimeMillis()
        val elapsed = (System.currentTimeMillis() - startTimeOffset) / 1000f
        timeBuffer.add(elapsed); chamberBuffer.add(chamberC); ambientBuffer.add(ambientC); heaterTempBuffer.add(heaterC)
        val ror = if (timeBuffer.size >= 3) {
            val t = timeBuffer.takeLast(3); val c = chamberBuffer.takeLast(3)
            val dt = t[2] - t[0]; if (dt > 0f) (c[2] - c[0]) / dt * 60f else 0f
        } else 0f
        // EMA over 5 samples: alpha = 2/(5+1) = 1/3
        rorEma = if (rorEma == 0f) ror else (ror / 3f) + (rorEma * 2f / 3f)
        rorBuffer.add(rorEma)
        while (timeBuffer.size > 600) { timeBuffer.removeAt(0); chamberBuffer.removeAt(0); ambientBuffer.removeAt(0); heaterTempBuffer.removeAt(0); rorBuffer.removeAt(0) }
        if (logger.isLogging && !useXread) logger.logEntry(RoasterRawFrame(0, ambientC, chamberC, heaterValue * 10, fanValue * 10, 0), fanValue, heaterValue, if (isCoolMode) "cool" else "run")
        updateTempChart(); updateControlChart()
    }

    private fun updateTempChart() {
        if (timeBuffer.isEmpty()) return
        val ci = timeBuffer.indices.map { Entry(timeBuffer[it], chamberBuffer[it]) }
        val ai = timeBuffer.indices.map { Entry(timeBuffer[it], ambientBuffer[it]) }
        val hi = timeBuffer.indices.map { Entry(timeBuffer[it], heaterTempBuffer[it]) }
        val ri = timeBuffer.indices.map { Entry(timeBuffer[it], rorBuffer[it]) }
        binding.tempChart.data = LineData(
            LineDataSet(ai, "Ambient").apply { color = Color.rgb(139, 195, 74); setDrawCircles(false); lineWidth = 1.5f; mode = LineDataSet.Mode.CUBIC_BEZIER },
            LineDataSet(hi, "Heater").apply { color = Color.rgb(255, 87, 34); setDrawCircles(false); lineWidth = 1.5f; mode = LineDataSet.Mode.CUBIC_BEZIER },
            LineDataSet(ci, "Chamber").apply { color = Color.rgb(78, 161, 255); setDrawCircles(false); lineWidth = 2.5f; mode = LineDataSet.Mode.CUBIC_BEZIER },
            LineDataSet(ri, "RoR").apply { color = Color.rgb(255, 193, 7); setDrawCircles(false); lineWidth = 1.5f; mode = LineDataSet.Mode.CUBIC_BEZIER }
        )
        binding.tempChart.notifyDataSetChanged()
        binding.tempChart.xAxis.axisMaximum = maxOf(timeBuffer.last() + 10f, 60f)
        binding.tempChart.axisLeft.axisMaximum = maxOf((chamberBuffer.maxOrNull() ?: 100f) + 10f, 250f)
        binding.tempChart.invalidate()
    }

    private fun updateControlChart() {
        val t = timeBuffer.lastOrNull() ?: return
        fanHistory.add(Entry(t, fanValue.toFloat())); heaterHistory.add(Entry(t, heaterValue.toFloat()))
        while (fanHistory.size > 600) fanHistory.removeAt(0); while (heaterHistory.size > 600) heaterHistory.removeAt(0)
        binding.controlChart.data = LineData(
            LineDataSet(fanHistory.toMutableList(), "Fan").apply { color = Color.rgb(78, 161, 255); setDrawCircles(false); lineWidth = 2f; mode = LineDataSet.Mode.STEPPED },
            LineDataSet(heaterHistory.toMutableList(), "Heater").apply { color = Color.rgb(255, 106, 61); setDrawCircles(false); lineWidth = 2f; mode = LineDataSet.Mode.STEPPED }
        )
        binding.controlChart.notifyDataSetChanged()
        binding.controlChart.xAxis.axisMaximum = binding.tempChart.xAxis.axisMaximum
        binding.controlChart.invalidate()
    }

    private fun connectToDevice(device: BleDeviceItem) {
        val bt = bluetoothService.bluetoothAdapter?.getRemoteDevice(device.address) ?: return
        binding.connectionStatus.text = "Connecting to ${device.name}..."
        binding.connectionStatus.setTextColor(Color.rgb(255, 193, 7))
        bluetoothService.connect(bt)
    }

    private fun startDeviceScan() {
        binding.scanStatus.text = "Scanning..."; deviceList.clear(); deviceAdapter?.notifyDataSetChanged()
        bluetoothService.startScan(
            onDeviceFound = { name, addr -> runOnUiThread { if (!deviceList.any { it.address == addr }) { deviceList.add(BleDeviceItem(name, addr)); deviceAdapter?.notifyDataSetChanged() } } },
            onScanFinished = { runOnUiThread { binding.scanStatus.text = if (deviceList.isEmpty()) "No devices found" else "Found ${deviceList.size} device(s)" } }
        )
    }

    private fun showDeviceDialog() { binding.deviceDialog.visibility = View.VISIBLE; startDeviceScan() }
    private fun hideDeviceDialog() { binding.deviceDialog.visibility = View.GONE; bluetoothService.stopScan() }
    private fun showMessage(msg: String) { binding.exportMessage.text = msg; binding.exportMessage.visibility = if (msg.isEmpty()) View.GONE else View.VISIBLE }

    override fun onDestroy() {
        stopDataPolling(); bluetoothService.disconnect(); super.onDestroy()
    }

    private fun startDataPolling() {
        stopDataPolling()
        pollHandler = android.os.Handler(android.os.Looper.getMainLooper())
        val r = object : Runnable {
            override fun run() {
                // Prefer XREAD; fallback to READ if XREAD unavailable
                bluetoothService.sendXreadCommand()
                pollHandler?.postDelayed(this, 1000L)
            }
        }
        pollRunnable = r
        pollHandler?.post(r)
    }

    private fun stopDataPolling() {
        pollRunnable?.let { pollHandler?.removeCallbacks(it) }
        pollHandler = null; pollRunnable = null
    }
}

class DeviceListAdapter(
    private val devices: List<MainActivity.BleDeviceItem>,
    private val onClick: (MainActivity.BleDeviceItem) -> Unit
) : androidx.recyclerview.widget.RecyclerView.Adapter<DeviceListAdapter.Holder>() {

    class Holder(val tv: TextView) : androidx.recyclerview.widget.RecyclerView.ViewHolder(tv)

    override fun onCreateViewHolder(parent: ViewGroup, p2: Int): Holder {
        val tv = TextView(parent.context).apply {
            setPadding(16, 16, 16, 16); textSize = 16f
            setTextColor(Color.WHITE); setBackgroundColor(Color.rgb(30, 30, 30))
        }
        return Holder(tv)
    }

    override fun onBindViewHolder(h: Holder, pos: Int) {
        val d = devices[pos]
        h.tv.text = "${d.name}\n${d.address}"
        h.tv.setOnClickListener { onClick(d) }
    }

    override fun getItemCount() = devices.size
}