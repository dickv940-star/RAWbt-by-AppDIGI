package com.appdigi.rawbt

import android.bluetooth.*
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.printservice.PrintJob
import android.print.PrintAttributes
import android.print.PrinterCapabilitiesInfo
import android.print.PrinterInfo
import android.printservice.PrintService
import android.printservice.PrinterDiscoverySession
import android.util.Log
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class RawbtPrintService : PrintService() {
    // A single worker serializes jobs for the one remembered BLE printer.
    // The small bounded queue prevents bursts from creating unlimited threads
    // or consuming unbounded memory.
    private val printExecutor = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(2)
    )

    override fun onCreatePrinterDiscoverySession(): PrinterDiscoverySession = RawbtDiscoverySession()

    override fun onPrintJobQueued(printJob: PrintJob) {
        printJob.start()
        try {
            printExecutor.execute { processPrintJob(printJob) }
        } catch (_: RejectedExecutionException) {
            printJob.fail("Antrean RAWbt penuh. Tunggu pekerjaan cetak sebelumnya selesai, lalu coba lagi.")
        }
    }

    private fun processPrintJob(printJob: PrintJob) {
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        try {
            val address = getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE)
                .getString("printer_address", null)
                ?: throw IllegalStateException("Buka RAWbt, hubungkan printer Bluetooth, lalu coba cetak lagi.")

            val documentFd = printJob.document.data
                ?: throw IllegalStateException("Data dokumen cetak tidak tersedia")
            pfd = documentFd
            val pdfRenderer = PdfRenderer(documentFd)
            renderer = pdfRenderer

            if (pdfRenderer.pageCount < 1) throw IllegalStateException("Dokumen kosong")

            for (pageIndex in 0 until pdfRenderer.pageCount) {
                val page = pdfRenderer.openPage(pageIndex)
                var bitmap: Bitmap? = null
                try {
                    val requestedWidthMils = printJob.info.attributes?.mediaSize?.widthMils ?: 3150
                    val width = if (requestedWidthMils <= 2400) 384 else 576
                    val height = (page.height.toFloat() * width / page.width)
                        .roundToInt()
                        .coerceAtLeast(1)

                    // Guard against pathological page dimensions exhausting device memory.
                    if (height > 12000) {
                        throw IllegalStateException("Halaman terlalu panjang untuk dicetak sekaligus.")
                    }

                    bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    Canvas(bitmap).drawColor(Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    val bytes = bitmapToEscPos(bitmap)
                    sendToPrinter(address, bytes)
                } finally {
                    bitmap?.recycle()
                    page.close()
                }
            }

            printJob.complete()
        } catch (e: Exception) {
            Log.e("RAWbtPrintService", "Print failed", e)
            try {
                printJob.fail(e.message ?: "RAWbt gagal mencetak dokumen")
            } catch (stateError: Exception) {
                Log.w("RAWbtPrintService", "Unable to mark print job as failed", stateError)
            }
        } finally {
            try { renderer?.close() } catch (e: Exception) {
                Log.w("RAWbtPrintService", "PDF renderer cleanup failed", e)
            }
            try { pfd?.close() } catch (e: Exception) {
                Log.w("RAWbtPrintService", "Document descriptor cleanup failed", e)
            }
        }
    }

    override fun onRequestCancelPrintJob(printJob: PrintJob) {
        printJob.cancel()
    }

    override fun onConnected() { super.onConnected() }
    override fun onDisconnected() { super.onDisconnected() }

    override fun onDestroy() {
        printExecutor.shutdown()
        super.onDestroy()
    }

    private inner class RawbtDiscoverySession : PrinterDiscoverySession() {
        private val rawbtPrinterId = generatePrinterId("rawbt-thermal")
        override fun onStartPrinterDiscovery(priorityList: MutableList<android.print.PrinterId>) {
            val roll58 = PrintAttributes.MediaSize("rawbt-58mm", "Thermal 58 mm", 2283, 10000)
            val roll80 = PrintAttributes.MediaSize("rawbt-80mm", "Thermal 80 mm", 3150, 10000)
            val capabilities = PrinterCapabilitiesInfo.Builder(rawbtPrinterId)
                .addMediaSize(roll58, true)
                .addMediaSize(roll80, false)
                .addResolution(PrintAttributes.Resolution("thermal203", "Thermal 203 dpi", 203, 203), true)
                .setColorModes(PrintAttributes.COLOR_MODE_MONOCHROME, PrintAttributes.COLOR_MODE_MONOCHROME)
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build()
            val printer = PrinterInfo.Builder(rawbtPrinterId, "RAWbt Thermal Printer", PrinterInfo.STATUS_IDLE)
                .setDescription("Menggunakan printer BLE terakhir yang dihubungkan di aplikasi RAWbt")
                .setCapabilities(capabilities)
                .build()
            addPrinters(listOf(printer))
        }
        override fun onStopPrinterDiscovery() { }
        override fun onValidatePrinters(printerIds: MutableList<android.print.PrinterId>) { }
        override fun onStartPrinterStateTracking(printerId: android.print.PrinterId) { }
        override fun onStopPrinterStateTracking(printerId: android.print.PrinterId) { }
        override fun onDestroy() { }
    }

    private fun bitmapToEscPos(source: Bitmap): ByteArray {
        val width = source.width
        val height = source.height
        val rowBytes = (width + 7) / 8
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0x1B,0x40,0x1B,0x61,0x00))
        out.write(byteArrayOf(0x1D,0x76,0x30,0x00,(rowBytes and 255).toByte(),(rowBytes shr 8).toByte(),(height and 255).toByte(),(height shr 8).toByte()))
        for (y in 0 until height) for (xb in 0 until rowBytes) {
            var value = 0
            for (bit in 0..7) {
                val x = xb * 8 + bit
                if (x < width) {
                    val pixel = source.getPixel(x,y)
                    val gray = (0.299 * Color.red(pixel) + 0.587 * Color.green(pixel) + 0.114 * Color.blue(pixel)).toInt()
                    if (gray < 160) value = value or (0x80 shr bit)
                }
            }
            out.write(value)
        }
        out.write(byteArrayOf(0x1B,0x64,0x03))
        return out.toByteArray()
    }

    @Suppress("DEPRECATION")
    private fun sendToPrinter(address: String, data: ByteArray) {
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        val device = manager.adapter.getRemoteDevice(address)
        val latch = CountDownLatch(1)
        var failure: String? = null
        var characteristic: BluetoothGattCharacteristic? = null
        val gatt = device.connectGatt(this, false, object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
                if (status == BluetoothGatt.GATT_SUCCESS && state == BluetoothProfile.STATE_CONNECTED) g.discoverServices()
                else if (state == BluetoothProfile.STATE_DISCONNECTED) { failure = "Koneksi printer terputus"; latch.countDown() }
            }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                characteristic = g.services.flatMap { it.characteristics }.firstOrNull {
                    it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                }
                if (characteristic == null) failure = "Printer tidak mendukung ESC/POS BLE"
                latch.countDown()
            }
        })
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) failure = "Timeout menghubungkan printer"
            if (failure != null) throw IllegalStateException(failure)
            val c = characteristic ?: throw IllegalStateException("Karakteristik printer tidak ditemukan")
            var offset = 0
            while (offset < data.size) {
                val end = minOf(offset + 180, data.size)
                val chunk = data.copyOfRange(offset,end)
                c.value = chunk
                c.writeType = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                if (!gatt.writeCharacteristic(c)) throw IllegalStateException("Pengiriman ke printer gagal")
                offset = end
                Thread.sleep(35)
            }
        } finally {
            try { gatt.disconnect() } catch (_: Exception) {}
            try { gatt.close() } catch (_: Exception) {}
        }
    }
}
