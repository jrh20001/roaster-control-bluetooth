package com.roastercontrol.bt.data

/**
 * A single data point from the roaster.
 */
data class RoasterDataPoint(
    val timeSec: Double,
    val ambientTemp: Float,      // °C (AT — SHT31)
    val chamberTemp: Float,      // °C (BT thermocouple, or ET fallback)
    val heaterTemp: Float,       // °C (TH2 thermistor, or ET fallback)
    val humidity: Int?,          // % (AH — SHT31, nullable)
    val fanSetting: Int,         // 0-10
    val heaterSetting: Int,      // 0-10
    val runCoolSetting: String,  // "run" or "cool"
    // XREAD extended fields (v2.1+)
    val th1: Float? = null,      // Heater temperature (TH1 thermistor)
    val th1Ok: Boolean = false,
    val th2: Float? = null,      // Chamber/bean temperature (TH2 thermistor)
    val th2Ok: Boolean = false,
    val et: Float? = null,       // Environmental temperature (ET thermocouple)
    val etOk: Boolean = false,
    val ah: Float? = null,       // Ambient humidity (AH)
    val ahOk: Boolean = false,
    val unit: Char = 'C'         // Temperature unit
) {
    fun toCsvRow(): String {
        return "$timeSec,$ambientTemp,$chamberTemp,$heaterTemp,${humidity ?: ""}," +
                "$fanSetting,$heaterSetting,$runCoolSetting," +
                "${th1 ?: ""},${if (th1Ok) 1 else 0}," +
                "${th2 ?: ""},${if (th2Ok) 1 else 0}," +
                "${et ?: ""},${if (etOk) 1 else 0}," +
                "${ah ?: ""},${if (ahOk) 1 else 0},$unit"
    }

    companion object {
        fun csvHeader(): String {
            return "time_sec,ambient_temp,chamber_temp,heater_temp,humidity," +
                    "fan_setting,heater_setting,run_cool_setting," +
                    "th1,th1_ok,th2,th2_ok,et,et_ok,ah,ah_ok,unit"
        }
    }
}

/**
 * Raw data frame received from the RoastLink CORE over BLE (legacy READ).
 * Format: counter,at,et,heater_pct,fan_pct,flag\r\n
 */
data class RoasterRawFrame(
    val counter: Int,
    val ambientTemp: Float,   // °F from device
    val envTemp: Float,       // °F from device (ET)
    val heaterPct: Int,       // Heater duty cycle 0-100%
    val fanPct: Int,          // Fan duty cycle 0-100%
    val flag: Int             // Status flags
) {
    /** Convert temperatures to Celsius */
    fun toCelsius(): RoasterRawFrame {
        return copy(
            ambientTemp = fToC(ambientTemp),
            envTemp = fToC(envTemp)
        )
    }
}

/**
 * XREAD data frame from firmware v1.1.0+.
 * Response format: XREAD;1;U=C;BT=...;BTOK=...;ET=...;ETOK=...;TH1=...;TH1OK=...;TH2=...;TH2OK=...;AT=...;ATOK=...;AH=...;AHOK=...
 *
 * Sensor mapping:
 *   TH1 = Heater temperature (thermistor GPIO1)
 *   TH2 = Chamber/Bean temperature (thermistor GPIO2)
 *   ET  = Environmental temperature (thermocouple)
 *   BT  = Bean temperature (thermocouple) — unused/OPEN
 *   AT  = Ambient temperature (SHT31)
 *   AH  = Ambient humidity (SHT31)
 */
data class XreadFrame(
    val version: Int,
    val unit: Char,          // 'C' or 'F'
    val bt: Float?,          // BT thermocouple (null = nan/open)
    val btOk: Boolean,
    val et: Float?,          // ET thermocouple
    val etOk: Boolean,
    val th1: Float?,         // TH1 thermistor (heater)
    val th1Ok: Boolean,
    val th2: Float?,         // TH2 thermistor (chamber/bean)
    val th2Ok: Boolean,
    val at: Float?,          // AT ambient (SHT31)
    val atOk: Boolean,
    val ah: Float?,          // AH humidity (SHT31)
    val ahOk: Boolean
)

/** Fahrenheit to Celsius */
fun fToC(f: Float) = (f - 32f) * 5f / 9f

/** Celsius to Fahrenheit */
fun cToF(c: Float) = c * 9f / 5f + 32f

/**
 * Result of parsing a BLE notification line.
 */
sealed class ParseResult {
    data class Data(val frame: RoasterRawFrame) : ParseResult()
    data class Xread(val frame: XreadFrame) : ParseResult()
    data object Invalid : ParseResult()
    data object Comment : ParseResult()
}

/**
 * Parses a BLE line. Handles both legacy READ (comma-separated) and XREAD (semicolon key=value).
 */
fun parseBleLine(line: String): ParseResult {
    val trimmed = line.trim()
    if (trimmed.isEmpty()) return ParseResult.Invalid
    if (trimmed.startsWith("#")) return ParseResult.Comment

    // Dispatch to XREAD parser if it's an XREAD response
    if (trimmed.startsWith("XREAD")) {
        val xr = parseXreadLine(trimmed) ?: return ParseResult.Invalid
        return ParseResult.Xread(xr)
    }

    // Legacy comma-separated format
    val parts = trimmed.split(",")
    if (parts.size < 6) return ParseResult.Invalid

    return try {
        val frame = RoasterRawFrame(
            counter = parts[0].toInt(),
            ambientTemp = parts[1].toFloat(),
            envTemp = parts[2].toFloat(),
            heaterPct = parts[3].toInt(),
            fanPct = parts[4].toInt(),
            flag = parts[5].toInt()
        )
        ParseResult.Data(frame)
    } catch (e: NumberFormatException) {
        ParseResult.Invalid
    }
}

/**
 * Parses an XREAD response line.
 * Format: XREAD;1;U=C;BT=nan;BTOK=0;ET=25.9;ETOK=1;TH1=126.3;TH1OK=1;...
 */
fun parseXreadLine(line: String): XreadFrame? {
    val trimmed = line.trim()
    val parts = trimmed.split(";")
    if (parts.size < 3 || parts[0] != "XREAD") return null

    val version = parts[1].toIntOrNull() ?: return null
    var unit = 'C'
    var bt: Float? = null; var btOk = false
    var et: Float? = null; var etOk = false
    var th1: Float? = null; var th1Ok = false
    var th2: Float? = null; var th2Ok = false
    var at: Float? = null; var atOk = false
    var ah: Float? = null; var ahOk = false

    for (i in 2 until parts.size) {
        val kv = parts[i].split("=", limit = 2)
        if (kv.size != 2) continue
        val value = kv[1]
        when (kv[0]) {
            "U" -> unit = value.firstOrNull() ?: 'C'
            "BT" -> bt = parseXreadFloat(value)
            "BTOK" -> btOk = value == "1"
            "ET" -> et = parseXreadFloat(value)
            "ETOK" -> etOk = value == "1"
            "TH1" -> th1 = parseXreadFloat(value)
            "TH1OK" -> th1Ok = value == "1"
            "TH2" -> th2 = parseXreadFloat(value)
            "TH2OK" -> th2Ok = value == "1"
            "AT" -> at = parseXreadFloat(value)
            "ATOK" -> atOk = value == "1"
            "AH" -> ah = parseXreadFloat(value)
            "AHOK" -> ahOk = value == "1"
        }
    }

    return XreadFrame(version, unit, bt, btOk, et, etOk, th1, th1Ok, th2, th2Ok, at, atOk, ah, ahOk)
}

/** Parse a float, returning null for "nan" */
private fun parseXreadFloat(s: String): Float? {
    if (s.equals("nan", ignoreCase = true)) return null
    val v = s.toFloatOrNull() ?: return null
    return if (v.isNaN()) null else v
}

/**
 * In-memory roast session logger.
 */
class RoastLogger {
    private val _data = mutableListOf<RoasterDataPoint>()
    val data: List<RoasterDataPoint> get() = _data.toList()

    var isLogging: Boolean = false
        private set
    var startTimeMs: Long = 0L
        private set
    var beanType: String = "generic"
        private set
    var batchSize: Int = 0
        private set

    fun start(beanType: String, batchSize: Int) {
        _data.clear()
        this.beanType = beanType.ifEmpty { "generic" }
        this.batchSize = batchSize
        this.startTimeMs = System.currentTimeMillis()
        this.isLogging = true
    }

    fun stop(): List<RoasterDataPoint> {
        isLogging = false
        return data
    }

    /** Log a data point from legacy READ frame */
    fun logEntry(temps: RoasterRawFrame, fan: Int, heater: Int, mode: String) {
        if (!isLogging) return
        val elapsed = (System.currentTimeMillis() - startTimeMs) / 1000.0
        val celsius = temps.toCelsius()
        _data.add(RoasterDataPoint(
            timeSec = elapsed,
            ambientTemp = celsius.ambientTemp,
            chamberTemp = celsius.envTemp,
            heaterTemp = celsius.envTemp,
            humidity = null,
            fanSetting = fan,
            heaterSetting = heater,
            runCoolSetting = mode
        ))
    }

    /** Log a data point from XREAD frame */
    fun logXread(xread: XreadFrame, fan: Int, heater: Int, mode: String) {
        if (!isLogging) return
        val elapsed = (System.currentTimeMillis() - startTimeMs) / 1000.0
        // Convert to Celsius if needed
        val mul = if (xread.unit == 'F') 1f else 1f  // XREAD already in unit field
        val toC = { v: Float? -> if (v != null && xread.unit == 'F') fToC(v) else v }
        _data.add(RoasterDataPoint(
            timeSec = elapsed,
            ambientTemp = toC(xread.at) ?: 0f,
            chamberTemp = toC(xread.bt) ?: toC(xread.et) ?: 0f,
            heaterTemp = toC(xread.th2) ?: toC(xread.et) ?: 0f,
            humidity = xread.ah?.toInt(),
            fanSetting = fan,
            heaterSetting = heater,
            runCoolSetting = mode,
            th1 = toC(xread.th1),
            th1Ok = xread.th1Ok,
            th2 = toC(xread.th2),
            th2Ok = xread.th2Ok,
            et = toC(xread.et),
            etOk = xread.etOk,
            ah = xread.ah,
            ahOk = xread.ahOk,
            unit = 'C'
        ))
    }

    fun isEmpty() = _data.isEmpty()
}