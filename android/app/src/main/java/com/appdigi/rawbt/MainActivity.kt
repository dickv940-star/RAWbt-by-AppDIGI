package com.appdigi.rawbt

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.*
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import java.util.UUID

class MainActivity : Activity() {
    private lateinit var web: WebView
    private var pendingShare: SharedFile? = null
    private var scanner: BluetoothLeScanner? = null
    private var scanCallback: ScanCallback? = null
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val devices = linkedMapOf<String, BluetoothDevice>()

    data class SharedFile(val name: String, val mime: String, val base64: String)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.allowFileAccess = false
        web.settings.allowContentAccess = false
        web.webChromeClient = WebChromeClient()
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                deliverPendingShare()
            }
        }
        web.addJavascriptInterface(NativeBridge(), "AndroidBridge")
        setContentView(web)
        handleIncomingIntent(intent)
        web.loadUrl(APP_URL)
        requestBluetoothPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
        if (::web.isInitialized && web.url != null) deliverPendingShare()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri = when (intent.action) {
            Intent.ACTION_SEND -> {
                if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                else @Suppress("DEPRECATION") (intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri)
            }
            Intent.ACTION_VIEW -> intent.data
            else -> null
        } ?: intent.clipData?.getItemAt(0)?.uri ?: return
        Thread {
            try {
                val mime = contentResolver.getType(uri) ?: intent.type ?: "application/octet-stream"
                if (!(mime.startsWith("image/") || mime == "application/pdf")) {
                    runOnUiThread { Toast.makeText(this, "RAWbt menerima file gambar atau PDF.", Toast.LENGTH_LONG).show() }
                    return@Thread
                }
                val name = queryName(uri) ?: if (mime == "application/pdf") "resi.pdf" else "resi-image"
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@Thread
                if (bytes.size > 25 * 1024 * 1024) {
                    runOnUiThread { Toast.makeText(this, "File terlalu besar (maksimal 25 MB).", Toast.LENGTH_LONG).show() }
                    return@Thread
                }
                pendingShare = SharedFile(name, mime, Base64.encodeToString(bytes, Base64.NO_WRAP))
                runOnUiThread { deliverPendingShare() }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "Tidak dapat membuka file: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun queryName(uri: Uri): String? {
        var cursor: Cursor? = null
        return try {
            cursor = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            if (cursor?.moveToFirst() == true) cursor.getString(0) else null
        } finally { cursor?.close() }
    }

    private fun deliverPendingShare() {
        if (pendingShare == null || !::web.isInitialized || web.url == null) return
        web.evaluateJavascript("window.rawbtNativeShareAvailable && window.rawbtNativeShareAvailable()", null)
    }

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            val missing = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
                .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 81)
        } else if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 81)
        }
    }

    inner class NativeBridge {
        @JavascriptInterface fun startScan() { runOnUiThread { scanPrinters() } }
        @JavascriptInterface fun connect(address: String) { runOnUiThread { connectPrinter(address) } }
        @JavascriptInterface fun send(base64: String) { sendBytes(Base64.decode(base64, Base64.DEFAULT)) }
        @JavascriptInterface fun consumeSharedFile(): String {
            val file = pendingShare ?: return ""
            pendingShare = null
            return org.json.JSONObject()
                .put("name", file.name)
                .put("mime", file.mime)
                .put("base64", file.base64)
                .toString()
        }
        @JavascriptInterface fun disconnect() { runOnUiThread { gatt?.disconnect(); gatt?.close(); gatt = null; writeChar = null } }
    }

    @SuppressLint("MissingPermission")
    private fun scanPrinters() {
        val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
        val adapter = manager.adapter
        if (adapter == null || !adapter.isEnabled) {
            web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus('Aktifkan Bluetooth Android terlebih dahulu')", null)
            return
        }
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
            requestBluetoothPermissions(); return
        }
        devices.clear()
        scanner = adapter.bluetoothLeScanner
        web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus('Memindai printer Bluetooth LE…')", null)
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val device = result.device
                devices[device.address] = device
            }
            override fun onScanFailed(errorCode: Int) {
                runOnUiThread { web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus('Bluetooth scan gagal: $errorCode')", null) }
            }
        }
        scanner?.startScan(scanCallback)
        web.postDelayed({
            try { scanner?.stopScan(scanCallback) } catch (_: Exception) {}
            val json = org.json.JSONArray()
            devices.forEach { (address, device) ->
                json.put(org.json.JSONObject().put("name", device.name ?: "Thermal Printer").put("address", address))
            }
            runOnUiThread {
                web.evaluateJavascript("window.rawbtNativeDevices && window.rawbtNativeDevices($json)", null)
            }
        }, 5000)
    }

    @SuppressLint("MissingPermission")
    private fun connectPrinter(address: String) {
        try {
            val manager = getSystemService(BLUETOOTH_SERVICE) as BluetoothManager
            val device = manager.adapter.getRemoteDevice(address)
            web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus('Menghubungkan ke printer…')", null)
            gatt?.close()
            gatt = device.connectGatt(this, false, object : BluetoothGattCallback() {
                override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                    if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                        g.discoverServices()
                    } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                        writeChar = null
                        runOnUiThread { web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus('Printer terputus')", null) }
                    }
                }
                override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                    writeChar = g.services.flatMap { it.characteristics }.firstOrNull {
                        it.properties and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0
                    }
                    if (writeChar != null) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("printer_address", address).apply()
                        runOnUiThread { web.evaluateJavascript("window.rawbtNativeConnected && window.rawbtNativeConnected(${org.json.JSONObject.quote(device.name ?: address)})", null) }
                    } else {
                        runOnUiThread { web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus('Printer tidak menyediakan karakteristik tulis ESC/POS')", null) }
                    }
                }
            })
        } catch (e: Exception) {
            web.evaluateJavascript("window.rawbtNativeStatus && window.rawbtNativeStatus(${org.json.JSONObject.quote(e.message ?: "Bluetooth error")})", null)
        }
    }

    private fun sendBytes(bytes: ByteArray) {
        Thread {
            try {
                val g = gatt ?: throw IllegalStateException("Hubungkan printer dahulu")
                val c = writeChar ?: throw IllegalStateException("Printer belum siap")
                var offset = 0
                while (offset < bytes.size) {
                    val end = minOf(offset + 180, bytes.size)
                    val chunk = bytes.copyOfRange(offset, end)
                    val ok = if (Build.VERSION.SDK_INT >= 33) {
                        g.writeCharacteristic(c, chunk, if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
                    } else {
                        @Suppress("DEPRECATION")
                        c.value = chunk
                        @Suppress("DEPRECATION")
                        c.writeType = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE != 0) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                        @Suppress("DEPRECATION")
                        g.writeCharacteristic(c)
                    }
                    if (!ok) throw IllegalStateException("Gagal mengirim data ke printer")
                    offset = end
                    Thread.sleep(25)
                }
                runOnUiThread { web.evaluateJavascript("window.rawbtNativeSendComplete && window.rawbtNativeSendComplete(true); window.rawbtNativeStatus && window.rawbtNativeStatus('Data cetak terkirim')", null) }
            } catch (e: Exception) {
                runOnUiThread { web.evaluateJavascript("window.rawbtNativeSendComplete && window.rawbtNativeSendComplete(false); window.rawbtNativeStatus && window.rawbtNativeStatus(${org.json.JSONObject.quote(e.message ?: "Print gagal")})", null) }
            }
        }.start()
    }

    override fun onDestroy() {
        try { scanner?.stopScan(scanCallback) } catch (_: Exception) {}
        gatt?.close()
        super.onDestroy()
    }

    companion object {
        const val APP_URL = "https://rawbt-appdigi.pages.dev"
        const val PREFS = "rawbt_native"
    }
}
