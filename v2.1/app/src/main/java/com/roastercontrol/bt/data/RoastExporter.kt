package com.roastercontrol.bt.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Handles saving roast session data to the phone's storage.
 * Saves CSV and optionally PNG files to Downloads/RoasterLogs/.
 */
class RoastExporter(private val context: Context) {

    companion object {
        private const val TAG = "RoastExporter"
        private const val DIR_NAME = "RoasterLogs"
    }

    private val dateFormat = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)

    data class ExportResult(
        val csvPath: String?,
        val pngPath: String?
    )

    /**
     * Export a roast session to CSV and optionally PNG.
     */
    fun export(
        data: List<RoasterDataPoint>,
        beanType: String,
        batchSize: Int,
        chartBitmap: Bitmap? = null
    ): ExportResult {
        if (data.isEmpty()) return ExportResult(null, null)

        val timestamp = dateFormat.format(Date())
        val root = "$timestamp-${beanType.replace(" ", "_")}-$batchSize"

        val csvPath = saveCsv(data, root)
        val pngPath = if (chartBitmap != null) savePng(chartBitmap, root) else null

        return ExportResult(csvPath, pngPath)
    }

    private fun saveCsv(data: List<RoasterDataPoint>, root: String): String? {
        return try {
            val csv = buildString {
                appendLine(RoasterDataPoint.csvHeader())
                data.forEach { appendLine(it.toCsvRow()) }
            }
            val filename = "$root.csv"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(filename, csv.toByteArray(), "text/csv")
            } else {
                writeToLegacyDir(filename, csv.toByteArray())
            }
            filename
        } catch (e: Exception) {
            Log.e(TAG, "CSV export failed", e)
            null
        }
    }

    private fun savePng(bitmap: Bitmap, root: String): String? {
        return try {
            val filename = "$root.png"
            val bytes = java.io.ByteArrayOutputStream().let { stream ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
                stream.toByteArray()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                writeViaMediaStore(filename, bytes, "image/png")
            } else {
                writeToLegacyDir(filename, bytes)
            }
            filename
        } catch (e: Exception) {
            Log.e(TAG, "PNG export failed", e)
            null
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private fun writeViaMediaStore(filename: String, data: ByteArray, mimeType: String) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, filename)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/$DIR_NAME")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val uri = context.contentResolver.insert(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
        ) ?: throw Exception("Failed to create MediaStore entry")

        context.contentResolver.openOutputStream(uri)?.use { it.write(data) }
            ?: throw Exception("Failed to write to MediaStore")

        values.clear()
        values.put(MediaStore.Downloads.IS_PENDING, 0)
        context.contentResolver.update(uri, values, null, null)
    }

    private fun writeToLegacyDir(filename: String, data: ByteArray) {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            DIR_NAME
        )
        dir.mkdirs()
        File(dir, filename).outputStream().use { it.write(data) }
    }
}