package com.example.running_remote

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

data class DiscoveredBleDevice(
    val name: String,
    val address: String,
    val rssi: Int,
    val isTreadmillCandidate: Boolean,
    val isSavedDevice: Boolean,
    val device: BluetoothDevice
)

enum class ProtocolMode(val label: String) {
    FITSHOW("FitShow (FFF0)"),
    FTMS("FTMS Estándar (1826)"),
    CUSTOM("Hex Personalizado")
}

class TreadmillBleController(private val context: Context) {
    private val prefs = context.getSharedPreferences("treadmill_prefs", Context.MODE_PRIVATE)
    private val bluetoothManager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    val scannedDevices = mutableStateListOf<DiscoveredBleDevice>()
    val logs = mutableStateListOf<String>()

    var isScanning by mutableStateOf(false)
        private set
    var connectionState by mutableStateOf("Desconectado")
        private set
    var isConnected by mutableStateOf(false)
        private set
    var connectedDeviceName by mutableStateOf<String?>(null)
        private set

    var savedAddress by mutableStateOf(prefs.getString("saved_mac", null))
        private set
    var savedAlias by mutableStateOf(prefs.getString("saved_alias", "Mi Cinta Toputure") ?: "Mi Cinta Toputure")
        private set

    var onlyShowTreadmills by mutableStateOf(true)

    var currentSpeedKmh by mutableFloatStateOf(0.0f)
    var targetSpeedKmh by mutableFloatStateOf(2.0f)
    var elapsedSeconds by mutableIntStateOf(0)
    var distanceMeters by mutableIntStateOf(0)

    var protocolMode by mutableStateOf(ProtocolMode.FITSHOW)

    // Custom hex commands editable by user after sniffing
    var customStartHex by mutableStateOf("02 53 01 00 00 00 00 00 52 03")
    var customStopHex by mutableStateOf("02 53 03 50 03")
    var customSpeedUpHex by mutableStateOf("")
    var customSpeedDownHex by mutableStateOf("")

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isConnected && protocolMode == ProtocolMode.FITSHOW) {
                // FitShow status heartbeat: 02 51 51 03
                sendRawBytes(byteArrayOf(0x02, 0x51, 0x51, 0x03), silentLog = true)
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    fun log(msg: String) {
        mainHandler.post {
            logs.add(0, msg)
            if (logs.size > 80) logs.removeAt(logs.lastIndex)
        }
    }

    fun saveDeviceAsFavorite(address: String, rawName: String?) {
        val cleanName = if (rawName.isNullOrBlank() || rawName == "Sin nombre") {
            "Mi Cinta Toputure"
        } else {
            rawName
        }
        prefs.edit()
            .putString("saved_mac", address)
            .putString("saved_alias", cleanName)
            .apply()
        savedAddress = address
        savedAlias = cleanName
        connectedDeviceName = cleanName
        log("Cinta guardada: $cleanName ($address)")
    }

    fun forgetSavedDevice() {
        prefs.edit().remove("saved_mac").remove("saved_alias").apply()
        savedAddress = null
        log("Cinta guardada eliminada")
    }

    @SuppressLint("MissingPermission")
    fun autoConnectIfSaved(): Boolean {
        val mac = savedAddress ?: return false
        val adapter = bluetoothAdapter ?: return false
        if (isConnected) return true
        return try {
            val device = adapter.getRemoteDevice(mac)
            stopScan()
            disconnect()
            connectionState = "Reconectando a $savedAlias..."
            connectedDeviceName = savedAlias
            log("Autoconectando a cinta guardada ($mac)...")
            bluetoothGatt = device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            true
        } catch (e: Exception) {
            log("No se pudo autoconectar: ${e.message}")
            false
        }
    }

    private val scanCallback = object : ScanCallback() {
        @SuppressLint("MissingPermission")
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val device = result.device ?: return
            val address = device.address ?: return
            val isSaved = address.equals(savedAddress, ignoreCase = true)

            // Check advertised service UUIDs for FitShow (FFF0 / FFE0) or FTMS (1826)
            val advertisedUuids = result.scanRecord?.serviceUuids?.map {
                it.uuid.toString().lowercase(Locale.ROOT)
            }.orEmpty()

            val hasFitShowOrFtmsService = advertisedUuids.any {
                it.contains("fff0") || it.contains("ffe0") || it.contains("1826")
            }

            val rawName = device.name ?: result.scanRecord?.deviceName
            val nameLooksLikeTreadmill = rawName?.lowercase(Locale.ROOT)?.let { n ->
                n.contains("fs") || n.contains("fit") || n.contains("toputure") ||
                    n.contains("urevo") || n.contains("sperax") || n.contains("tread") ||
                    n.contains("walk")
            } == true

            val isCandidate = isSaved || hasFitShowOrFtmsService || nameLooksLikeTreadmill

            val displayName = when {
                isSaved -> "⭐ $savedAlias"
                !rawName.isNullOrBlank() && hasFitShowOrFtmsService -> "🏃 $rawName (FitShow)"
                !rawName.isNullOrBlank() -> rawName
                hasFitShowOrFtmsService -> "🏃 Cinta Toputure / FitShow"
                else -> "Dispositivo sin nombre"
            }

            mainHandler.post {
                val existingIndex = scannedDevices.indexOfFirst { it.address == address }
                val entry = DiscoveredBleDevice(
                    name = displayName,
                    address = address,
                    rssi = result.rssi,
                    isTreadmillCandidate = isCandidate,
                    isSavedDevice = isSaved,
                    device = device
                )
                if (existingIndex >= 0) {
                    scannedDevices[existingIndex] = entry
                } else {
                    scannedDevices.add(entry)
                }

                // If we are scanning and find the saved treadmill, auto-connect immediately!
                if (isSaved && !isConnected && bluetoothGatt == null) {
                    connect(entry)
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            log("Error escaneando BLE: código $errorCode")
            isScanning = false
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        val scanner = bluetoothAdapter?.bluetoothLeScanner
        if (scanner == null) {
            log("Bluetooth apagado o no disponible")
            return
        }
        if (isScanning) return
        scannedDevices.clear()
        isScanning = true
        log("Escaneando cintas BLE cercanas...")
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        scanner.startScan(null, settings, scanCallback)
        mainHandler.postDelayed({ stopScan() }, 10_000L)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!isScanning) return
        try {
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(scanCallback)
        } catch (_: Exception) {
        }
        isScanning = false
        log("Escaneo finalizado (${scannedDevices.size} dispositivos)")
    }

    @SuppressLint("MissingPermission")
    fun connect(device: DiscoveredBleDevice) {
        stopScan()
        disconnect()
        connectionState = "Conectando a ${device.name}..."
        connectedDeviceName = device.name
        log("Conectando a ${device.name} (${device.address})...")
        bluetoothGatt = device.device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        mainHandler.removeCallbacks(pollRunnable)
        try {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        } catch (_: Exception) {
        }
        bluetoothGatt = null
        writeCharacteristic = null
        isConnected = false
        connectionState = "Desconectado"
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                mainHandler.post {
                    isConnected = true
                    connectionState = "Conectado • Buscando servicios..."
                }
                log("Conectado. Descubriendo servicios GATT...")
                gatt.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                mainHandler.post {
                    mainHandler.removeCallbacks(pollRunnable)
                    isConnected = false
                    connectionState = "Desconectado"
                    writeCharacteristic = null
                }
                log("Desconectado de la cinta (status=$status)")
            }
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("Error descubriendo servicios: $status")
                return
            }

            var foundWrite: BluetoothGattCharacteristic? = null
            var notifyChar: BluetoothGattCharacteristic? = null

            for (service in gatt.services) {
                val sUuid = service.uuid.toString().lowercase(Locale.ROOT)
                log("Servicio: ${shortUuid(sUuid)}")
                for (ch in service.characteristics) {
                    val cUuid = ch.uuid.toString().lowercase(Locale.ROOT)
                    val props = ch.properties
                    val canWrite = (props and (BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE)) != 0
                    val canNotify = (props and (BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE)) != 0
                    log("  ↳ Char ${shortUuid(cUuid)} [W:$canWrite N:$canNotify]")

                    // FitShow FFF2 / FFE2 or FTMS 2AD9
                    if (cUuid.contains("fff2") || cUuid.contains("ffe2") || cUuid.contains("2ad9")) {
                        foundWrite = ch
                        if (cUuid.contains("2ad9")) {
                            mainHandler.post { protocolMode = ProtocolMode.FTMS }
                        }
                    } else if (foundWrite == null && canWrite && (sUuid.contains("fff0") || sUuid.contains("ffe0"))) {
                        foundWrite = ch
                    }

                    // FitShow FFF1 / FFE1 or FTMS 2ACD
                    if (cUuid.contains("fff1") || cUuid.contains("ffe1") || cUuid.contains("2acd")) {
                        notifyChar = ch
                    } else if (notifyChar == null && canNotify && (sUuid.contains("fff0") || sUuid.contains("ffe0"))) {
                        notifyChar = ch
                    }
                }
            }

            writeCharacteristic = foundWrite
            mainHandler.post {
                if (foundWrite != null) {
                    // Automatically remember this MAC address as the user's Toputure treadmill!
                    saveDeviceAsFavorite(gatt.device.address, gatt.device.name)
                    connectionState = "Conectada ($savedAlias)"
                } else {
                    connectionState = "Conectado (sin canal FFF2/2AD9)"
                }
            }

            if (notifyChar != null) {
                enableNotifications(gatt, notifyChar)
            }

            mainHandler.postDelayed(pollRunnable, 1200L)
        }

        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray
        ) {
            handleIncomingBytes(characteristic.uuid, value)
        }

        @Deprecated("Deprecated in Java")
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic
        ) {
            @Suppress("DEPRECATION")
            val value = characteristic.value ?: return
            handleIncomingBytes(characteristic.uuid, value)
        }
    }

    @SuppressLint("MissingPermission")
    private fun enableNotifications(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
        gatt.setCharacteristicNotification(characteristic, true)
        val cccdUuid = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        val descriptor = characteristic.getDescriptor(cccdUuid)
        if (descriptor != null) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                @Suppress("DEPRECATION")
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                @Suppress("DEPRECATION")
                gatt.writeDescriptor(descriptor)
            }
            log("Suscrito a notificaciones en ${shortUuid(characteristic.uuid.toString())}")
        }
    }

    private fun handleIncomingBytes(uuid: UUID, bytes: ByteArray) {
        val hex = bytes.toHexString()
        // Parse FitShow status notification: 02 51 <status> <speed_x10> <incline> <timeL> <timeH> <distL> <distH> ...
        if (bytes.size >= 5 && bytes[0] == 0x02.toByte() && (bytes[1] == 0x51.toByte() || bytes[1] == 0x53.toByte())) {
            val status = bytes[2].toInt() and 0xFF
            if (bytes.size >= 14) {
                val speedTenths = bytes[3].toInt() and 0xFF
                val timeSec = (bytes[5].toInt() and 0xFF) or ((bytes[6].toInt() and 0xFF) shl 8)
                val dist = (bytes[7].toInt() and 0xFF) or ((bytes[8].toInt() and 0xFF) shl 8)
                mainHandler.post {
                    currentSpeedKmh = speedTenths / 10f
                    if (currentSpeedKmh > 0f) {
                        targetSpeedKmh = currentSpeedKmh
                    }
                    elapsedSeconds = timeSec
                    distanceMeters = dist
                }
                return
            } else if (status == 0) {
                mainHandler.post { currentSpeedKmh = 0f }
            }
        }
        log("RX [${shortUuid(uuid.toString())}]: $hex")
    }

    fun startTreadmill() {
        when (protocolMode) {
            ProtocolMode.FITSHOW -> {
                // FitShow SYS_CONTROL_START (0x53 0x01) + default weight/params
                sendFitShowPayload(byteArrayOf(0x53, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00))
                mainHandler.post {
                    if (currentSpeedKmh == 0f) targetSpeedKmh = 1.5f
                }
            }
            ProtocolMode.FTMS -> {
                // FTMS Request Control (0x00) then Start/Resume (0x07)
                sendRawBytes(byteArrayOf(0x00))
                mainHandler.postDelayed({ sendRawBytes(byteArrayOf(0x07)) }, 250L)
            }
            ProtocolMode.CUSTOM -> sendHexString(customStartHex)
        }
    }

    fun stopTreadmill() {
        when (protocolMode) {
            ProtocolMode.FITSHOW -> {
                // FitShow SYS_CONTROL_STOP (0x53 0x03)
                sendFitShowPayload(byteArrayOf(0x53, 0x03))
            }
            ProtocolMode.FTMS -> {
                // FTMS Stop (0x08, 0x01)
                sendRawBytes(byteArrayOf(0x08, 0x01))
            }
            ProtocolMode.CUSTOM -> sendHexString(customStopHex)
        }
    }

    fun setSpeed(kmh: Float) {
        val clamped = kmh.coerceIn(0.5f, 12.0f)
        val roundedTenths = (clamped * 10f).roundToInt()
        targetSpeedKmh = roundedTenths / 10f

        when (protocolMode) {
            ProtocolMode.FITSHOW -> {
                // FitShow SYS_CONTROL_TARGET (0x53 0x02 <speed_x10> <incline>)
                sendFitShowPayload(byteArrayOf(0x53, 0x02, roundedTenths.toByte(), 0x00))
                currentSpeedKmh = targetSpeedKmh
            }
            ProtocolMode.FTMS -> {
                // FTMS Set Target Speed (0x02, uint16 in 0.01 km/h)
                val speedHundredths = roundedTenths * 10
                val low = (speedHundredths and 0xFF).toByte()
                val high = ((speedHundredths shr 8) and 0xFF).toByte()
                sendRawBytes(byteArrayOf(0x02, low, high))
                currentSpeedKmh = targetSpeedKmh
            }
            ProtocolMode.CUSTOM -> {
                log("En modo Hex Personalizado usa los botones + / - o envía trama manual")
            }
        }
    }

    fun adjustSpeed(deltaKmh: Float) {
        if (protocolMode == ProtocolMode.CUSTOM) {
            val hexToUse = if (deltaKmh > 0) customSpeedUpHex else customSpeedDownHex
            if (hexToUse.isNotBlank()) {
                sendHexString(hexToUse)
                return
            }
        }
        val base = if (currentSpeedKmh > 0f) currentSpeedKmh else targetSpeedKmh
        setSpeed(base + deltaKmh)
    }

    /**
     * Builds a FitShow frame: [0x02, ...payload..., XOR_CHECKSUM, 0x03]
     */
    fun sendFitShowPayload(payload: ByteArray) {
        var fcs = 0
        for (b in payload) {
            fcs = fcs xor (b.toInt() and 0xFF)
        }
        val packet = ByteArray(payload.size + 3)
        packet[0] = 0x02
        System.arraycopy(payload, 0, packet, 1, payload.size)
        packet[payload.size + 1] = fcs.toByte()
        packet[payload.size + 2] = 0x03
        sendRawBytes(packet)
    }

    fun sendHexString(hexString: String) {
        val cleaned = hexString.replace("0x", "", ignoreCase = true)
            .replace("[^0-9A-Fa-f]".toRegex(), "")
        if (cleaned.isEmpty() || cleaned.length % 2 != 0) {
            log("Hex inválido: '$hexString'")
            return
        }
        val bytes = ByteArray(cleaned.length / 2) { i ->
            cleaned.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        sendRawBytes(bytes)
    }

    @SuppressLint("MissingPermission")
    fun sendRawBytes(bytes: ByteArray, silentLog: Boolean = false) {
        val gatt = bluetoothGatt
        val ch = writeCharacteristic
        if (gatt == null || ch == null) {
            if (!silentLog) log("No conectado a característica de escritura")
            return
        }
        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(ch, bytes, writeType)
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = writeType
            @Suppress("DEPRECATION")
            ch.value = bytes
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(ch)
        }
        if (!silentLog) {
            log("TX: ${bytes.toHexString()}")
        }
    }

    private fun shortUuid(uuid: String): String =
        if (uuid.startsWith("0000") && uuid.length >= 8) "0x${uuid.substring(4, 8).uppercase()}" else uuid

    private fun ByteArray.toHexString(): String =
        joinToString(" ") { String.format(Locale.ROOT, "%02X", it) }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF4ADE80),
                    secondary = Color(0xFF38BDF8),
                    tertiary = Color(0xFFF87171),
                    background = Color(0xFF0F172A),
                    surface = Color(0xFF1E293B)
                )
            ) {
                TreadmillRemoteScreen()
            }
        }
    }
}

@Composable
fun TreadmillRemoteScreen() {
    val context = LocalContext.current
    val controller = remember { TreadmillBleController(context) }
    var showDevicePicker by remember { mutableStateOf(false) }
    var showCustomHexDialog by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }

    val requiredPermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.BLUETOOTH,
                Manifest.permission.BLUETOOTH_ADMIN
            )
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val allGranted = result.values.all { it }
        if (allGranted) {
            if (!controller.autoConnectIfSaved()) {
                showDevicePicker = true
                controller.startScan()
            }
        } else {
            controller.log("Permisos Bluetooth denegados")
        }
    }

    // Try auto-connecting to the saved Toputure treadmill on startup!
    LaunchedEffect(Unit) {
        val hasPerms = requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (hasPerms && controller.savedAddress != null) {
            controller.autoConnectIfSaved()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            controller.disconnect()
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color(0xFF0F172A)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Header & Connection Pill
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color(0xFF1E293B))
                            .clickable {
                                val hasPerms = requiredPermissions.all {
                                    ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                                }
                                if (hasPerms) {
                                    showDevicePicker = true
                                    controller.startScan()
                                } else {
                                    permissionLauncher.launch(requiredPermissions)
                                }
                            }
                            .padding(horizontal = 14.dp, vertical = 8.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(if (controller.isConnected) Color(0xFF4ADE80) else Color(0xFFF87171))
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = when {
                                controller.isConnected -> controller.connectedDeviceName ?: "Mi Cinta Toputure"
                                controller.savedAddress != null -> "Conectar a ${controller.savedAlias}"
                                else -> "Buscar Cinta Toputure"
                            },
                            color = Color.White,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (!controller.isConnected && controller.savedAddress != null) {
                            TextButton(onClick = { controller.autoConnectIfSaved() }) {
                                Text("Reconectar", color = Color(0xFF4ADE80), fontSize = 13.sp)
                            }
                        }
                        TextButton(onClick = { showCustomHexDialog = true }) {
                            Text("Protocolo", color = Color(0xFF38BDF8), fontSize = 13.sp)
                        }
                        TextButton(onClick = { showLogs = !showLogs }) {
                            Text(if (showLogs) "Ocultar" else "Log", color = Color(0xFF94A3B8), fontSize = 13.sp)
                        }
                    }
                }

                Text(
                    text = "${controller.connectionState} • ${
                        if (controller.savedAddress != null) "MAC guardada: ${controller.savedAddress}" else "Se guardará al conectar 1 vez"
                    }",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            // Remote Control Body (looks like a physical treadmill remote)
            Card(
                modifier = Modifier
                    .width(300.dp)
                    .border(2.dp, Color(0xFF334155), RoundedCornerShape(44.dp)),
                shape = RoundedCornerShape(44.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
                elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    // LED Display Window
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0xFF090D16))
                            .border(1.dp, Color(0xFF334155), RoundedCornerShape(24.dp))
                            .padding(vertical = 16.dp, horizontal = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = String.format(Locale.ROOT, "%.1f", if (controller.currentSpeedKmh > 0f) controller.currentSpeedKmh else controller.targetSpeedKmh),
                            color = Color(0xFF4ADE80),
                            fontSize = 48.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace
                        )
                        Text(
                            text = "KM / H",
                            color = Color(0xFF64748B),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.sp
                        )

                        if (controller.elapsedSeconds > 0 || controller.distanceMeters > 0) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceEvenly
                            ) {
                                val mins = controller.elapsedSeconds / 60
                                val secs = controller.elapsedSeconds % 60
                                Text(
                                    text = String.format(Locale.ROOT, "%02d:%02d", mins, secs),
                                    color = Color(0xFF94A3B8),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                                Text(
                                    text = "${controller.distanceMeters} m",
                                    color = Color(0xFF94A3B8),
                                    fontSize = 13.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }

                    // Speed + Button
                    Button(
                        onClick = { controller.adjustSpeed(+0.5f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                    ) {
                        Text("+", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }

                    // Center START / STOP Buttons
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Button(
                            onClick = { controller.startTreadmill() },
                            modifier = Modifier
                                .weight(1f)
                                .height(72.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A))
                        ) {
                            Text(
                                text = "START",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }

                        Button(
                            onClick = { controller.stopTreadmill() },
                            modifier = Modifier
                                .weight(1f)
                                .height(72.dp),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626))
                        ) {
                            Text(
                                text = "STOP",
                                fontSize = 16.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                    }

                    // Speed - Button
                    Button(
                        onClick = { controller.adjustSpeed(-0.5f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                        shape = RoundedCornerShape(22.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                    ) {
                        Text("−", fontSize = 32.sp, fontWeight = FontWeight.Bold, color = Color.White)
                    }

                    // Quick Speed Presets (2, 3, 4, 5 km/h)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(2.0f, 3.0f, 4.0f, 5.0f).forEach { preset ->
                            FilledTonalButton(
                                onClick = { controller.setSpeed(preset) },
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(14.dp),
                                colors = ButtonDefaults.filledTonalButtonColors(
                                    containerColor = Color(0xFF0F172A),
                                    contentColor = Color(0xFF38BDF8)
                                ),
                                contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp)
                            ) {
                                Text(
                                    text = "${preset.toInt()}",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                }
            }

            // Collapsible BLE Sniffer / Packet Logger
            if (showLogs) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(150.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = Color(0xFF090D16)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Monitor BLE (Servicios y Paquetes Hex)",
                                color = Color(0xFF38BDF8),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Limpiar",
                                color = Color(0xFF64748B),
                                fontSize = 11.sp,
                                modifier = Modifier.clickable { controller.logs.clear() }
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(controller.logs) { line ->
                                Text(
                                    text = line,
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            } else {
                Text(
                    text = if (controller.savedAddress != null) {
                        "Tu Toputure (${controller.savedAddress}) se conectará sola al abrir la app"
                    } else {
                        "Conéctate 1 vez a tu cinta y quedará guardada para siempre"
                    },
                    color = Color(0xFF64748B),
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center
                )
            }
        }
    }

    // BLE Device Scanner Dialog
    if (showDevicePicker) {
        val displayedDevices = remember(
            controller.scannedDevices.size,
            controller.onlyShowTreadmills,
            controller.scannedDevices.toList()
        ) {
            val all = controller.scannedDevices.toList()
            val filtered = if (controller.onlyShowTreadmills) {
                // Keep detected FitShow/Toputure candidates OR very close devices (RSSI >= -72 dBm)
                val candidates = all.filter { it.isTreadmillCandidate || it.rssi >= -72 }
                candidates.ifEmpty { all }
            } else {
                all
            }
            filtered.sortedByDescending { item ->
                when {
                    item.isSavedDevice -> 10_000 + item.rssi
                    item.isTreadmillCandidate -> 5_000 + item.rssi
                    else -> item.rssi
                }
            }
        }

        AlertDialog(
            onDismissRequest = {
                controller.stopScan()
                showDevicePicker = false
            },
            title = {
                Text(
                    text = if (controller.isScanning) "Buscando tu Toputure..." else "Seleccionar cinta",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FilterChip(
                            selected = controller.onlyShowTreadmills,
                            onClick = { controller.onlyShowTreadmills = true },
                            label = { Text("Cintas / Cercanos", fontSize = 12.sp) }
                        )
                        FilterChip(
                            selected = !controller.onlyShowTreadmills,
                            onClick = { controller.onlyShowTreadmills = false },
                            label = { Text("Todos (${controller.scannedDevices.size})", fontSize = 12.sp) }
                        )
                    }

                    if (displayedDevices.isEmpty()) {
                        Text(
                            text = "Buscando dispositivos cercanos... Acerca el móvil a la pantalla de la Toputure.",
                            color = Color(0xFF94A3B8),
                            fontSize = 13.sp
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier.height(260.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(displayedDevices, key = { it.address }) { item ->
                                val borderColor = when {
                                    item.isSavedDevice -> Color(0xFF4ADE80)
                                    item.isTreadmillCandidate -> Color(0xFF38BDF8)
                                    else -> Color.Transparent
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Color(0xFF0F172A))
                                        .border(1.dp, borderColor, RoundedCornerShape(12.dp))
                                        .clickable {
                                            showDevicePicker = false
                                            controller.connect(item)
                                        }
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.name,
                                            color = Color.White,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 14.sp
                                        )
                                        Text(
                                            text = item.address,
                                            color = Color(0xFF64748B),
                                            fontSize = 11.sp,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                    Text(
                                        text = "${item.rssi} dBm",
                                        color = if (item.rssi >= -65) Color(0xFF4ADE80) else Color(0xFF94A3B8),
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (controller.isScanning) controller.stopScan() else controller.startScan()
                    }
                ) {
                    Text(if (controller.isScanning) "Detener" else "Reescanear")
                }
            },
            dismissButton = {
                if (controller.savedAddress != null) {
                    TextButton(
                        onClick = {
                            controller.forgetSavedDevice()
                        }
                    ) {
                        Text("Olvidar guardada", color = Color(0xFFF87171))
                    }
                }
                TextButton(
                    onClick = {
                        controller.stopScan()
                        showDevicePicker = false
                    }
                ) {
                    Text("Cerrar")
                }
            }
        )
    }

    // Protocol & Custom Hex Dialog (for pasting sniffed Wireshark/HCI hex packets)
    if (showCustomHexDialog) {
        var manualHex by remember { mutableStateOf("02 53 01 00 00 00 00 00 52 03") }
        AlertDialog(
            onDismissRequest = { showCustomHexDialog = false },
            title = { Text("Protocolo BLE y Comandos Hex", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    ProtocolMode.entries.forEach { mode ->
                        OutlinedButton(
                            onClick = { controller.protocolMode = mode },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (controller.protocolMode == mode) Color(0xFF334155) else Color.Transparent
                            )
                        ) {
                            Text(mode.label, color = Color.White)
                        }
                    }

                    if (controller.protocolMode == ProtocolMode.CUSTOM) {
                        OutlinedTextField(
                            value = controller.customStartHex,
                            onValueChange = { controller.customStartHex = it },
                            label = { Text("Hex START") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = controller.customStopHex,
                            onValueChange = { controller.customStopHex = it },
                            label = { Text("Hex STOP") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = controller.customSpeedUpHex,
                            onValueChange = { controller.customSpeedUpHex = it },
                            label = { Text("Hex Velocidad +") },
                            singleLine = true
                        )
                        OutlinedTextField(
                            value = controller.customSpeedDownHex,
                            onValueChange = { controller.customSpeedDownHex = it },
                            label = { Text("Hex Velocidad -") },
                            singleLine = true
                        )
                    }

                    OutlinedTextField(
                        value = manualHex,
                        onValueChange = { manualHex = it },
                        label = { Text("Probar trama Hex en vivo") },
                        singleLine = true
                    )
                    Button(
                        onClick = { controller.sendHexString(manualHex) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Enviar trama Hex ahora")
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showCustomHexDialog = false }) {
                    Text("Listo")
                }
            }
        )
    }
}
