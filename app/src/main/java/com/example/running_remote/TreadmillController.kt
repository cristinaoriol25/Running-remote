package com.example.running_remote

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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

object TreadmillManager {
    @Volatile
    private var instance: TreadmillBleController? = null

    fun get(context: Context): TreadmillBleController {
        return instance ?: synchronized(this) {
            instance ?: TreadmillBleController(context.applicationContext).also { instance = it }
        }
    }
}

class TreadmillBleController(private val appContext: Context) {
    private val prefs = appContext.getSharedPreferences("treadmill_prefs", Context.MODE_PRIVATE)
    private val bluetoothManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager?.adapter
    private val mainHandler = Handler(Looper.getMainLooper())

    val scannedDevices = mutableStateListOf<DiscoveredBleDevice>()
    val logs = mutableStateListOf<String>()
    val routines = mutableStateListOf<TreadmillRoutine>()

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

    var runState by mutableStateOf(TreadmillRunState.STOPPED)
        private set
    var currentSpeedKmh by mutableFloatStateOf(0.0f)
    var targetSpeedKmh by mutableFloatStateOf(2.0f)
    var elapsedSeconds by mutableIntStateOf(0)
    var distanceMeters by mutableIntStateOf(0)

    // Routine execution state
    var activeRoutine by mutableStateOf<TreadmillRoutine?>(null)
        private set
    var routineElapsedSeconds by mutableIntStateOf(0)
        private set
    var isRoutinePaused by mutableStateOf(false)
        private set

    var protocolMode by mutableStateOf(ProtocolMode.FITSHOW)

    // Custom hex commands editable by user
    var customStartHex by mutableStateOf("02 53 01 00 00 00 00 00 52 03")
    var customPauseHex by mutableStateOf("02 53 0A 59 03")
    var customStopHex by mutableStateOf("02 53 03 50 03")
    var customSpeedUpHex by mutableStateOf("")
    var customSpeedDownHex by mutableStateOf("")

    private var bluetoothGatt: BluetoothGatt? = null
    private var writeCharacteristic: BluetoothGattCharacteristic? = null

    private var lastFitShowStatus: Int = -1
    private var lastReportedSpeedKmh: Float = 0f
    private var lastStartCommandMs: Long = 0L
    private var speedBeforePause: Float = 2.0f
    private var localSessionSeconds: Int = 0
    private val triggeredRoutineStepIndices = mutableSetOf<Int>()

    private var pendingPauseFallbackRunnable: Runnable? = null
    private var pendingRoutineSpeedRunnable: Runnable? = null
    private var pendingRoutineTargetSpeed: Float? = null
    private var pendingRoutineSpeedRetriesLeft: Int = 0

    init {
        routines.addAll(RoutineStorage.load(prefs))
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (isConnected && protocolMode == ProtocolMode.FITSHOW) {
                // FitShow status heartbeat: 02 51 51 03
                sendRawBytes(byteArrayOf(0x02, 0x51, 0x51, 0x03), silentLog = true)
                mainHandler.postDelayed(this, 1000L)
            }
        }
    }

    private val sessionTickerRunnable = object : Runnable {
        override fun run() {
            if (runState == TreadmillRunState.STOPPED) return

            if (runState == TreadmillRunState.RUNNING) {
                localSessionSeconds++
                if (elapsedSeconds == 0) {
                    elapsedSeconds = localSessionSeconds
                }

                val routine = activeRoutine
                if (routine != null && !isRoutinePaused) {
                    routineElapsedSeconds++
                    evaluateRoutineTick(routine)
                }
            }

            if (runState != TreadmillRunState.STOPPED) {
                TreadmillForegroundService.update(appContext)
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

    // --- Routine CRUD ---

    fun saveRoutine(routine: TreadmillRoutine) {
        val cleaned = routine.copy(
            name = routine.name.trim().ifEmpty { "Mi Rutina" },
            steps = routine.steps
                .distinctBy { it.atSeconds }
                .sortedBy { it.atSeconds }
        )
        val idx = routines.indexOfFirst { it.id == cleaned.id }
        if (idx >= 0) {
            routines[idx] = cleaned
        } else {
            routines.add(0, cleaned)
        }
        RoutineStorage.save(prefs, routines.toList())
        log("Rutina guardada: ${cleaned.name}")
    }

    fun deleteRoutine(routineId: String) {
        if (activeRoutine?.id == routineId) {
            cancelRoutineToManual()
        }
        routines.removeAll { it.id == routineId }
        RoutineStorage.save(prefs, routines.toList())
    }

    // --- Routine Execution ---

    fun startRoutine(routine: TreadmillRoutine) {
        val normalized = routine.copy(
            steps = routine.steps.distinctBy { it.atSeconds }.sortedBy { it.atSeconds }
        )
        if (normalized.steps.isEmpty()) {
            log("La rutina no tiene pasos configurados")
            return
        }

        cancelPendingRoutineRunnables()
        val wasRunning = runState == TreadmillRunState.RUNNING
        activeRoutine = normalized
        routineElapsedSeconds = 0
        isRoutinePaused = false
        triggeredRoutineStepIndices.clear()

        log("Iniciando rutina: ${normalized.name}")

        if (!wasRunning) {
            startTreadmill(keepRoutine = true)
        } else {
            TreadmillForegroundService.startOrUpdate(appContext)
            ensureSessionTickerRunning()
        }

        val initialStepIndex = normalized.steps.indexOfFirst { it.atSeconds == 0 }
        if (initialStepIndex >= 0) {
            val initialSpeed = normalized.steps[initialStepIndex].speedKmh
            triggeredRoutineStepIndices.add(initialStepIndex)
            targetSpeedKmh = initialSpeed
            applyRoutineSpeedWithRetry(
                speedKmh = initialSpeed,
                waitForStartCountdown = !wasRunning
            )
        }

        TreadmillForegroundService.startOrUpdate(appContext)
    }

    private fun applyRoutineSpeedWithRetry(speedKmh: Float, waitForStartCountdown: Boolean) {
        cancelPendingRoutineRunnables()
        pendingRoutineTargetSpeed = speedKmh
        pendingRoutineSpeedRetriesLeft = if (waitForStartCountdown) 7 else 4

        if (!waitForStartCountdown) {
            setSpeed(speedKmh, fromRoutine = true)
            scheduleRoutineSpeedVerification(delayMs = 1200L)
        } else {
            // Wait for 3-2-1 start countdown (status == 3 triggers early, fallback starts at 3.5s)
            scheduleRoutineSpeedVerification(delayMs = 3500L)
        }
    }

    private fun scheduleRoutineSpeedVerification(delayMs: Long) {
        pendingRoutineSpeedRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = Runnable {
            val target = pendingRoutineTargetSpeed ?: return@Runnable
            if (activeRoutine == null || runState != TreadmillRunState.RUNNING || isRoutinePaused) {
                pendingRoutineTargetSpeed = null
                return@Runnable
            }

            // If telemetry already confirms treadmill reached target speed, we're done!
            val confirmedByTelemetry = lastReportedSpeedKmh > 0f &&
                kotlin.math.abs(lastReportedSpeedKmh - target) < 0.15f &&
                (lastFitShowStatus == 3 || protocolMode != ProtocolMode.FITSHOW)
            if (confirmedByTelemetry) {
                pendingRoutineTargetSpeed = null
                return@Runnable
            }

            // If FitShow explicitly reports countdown (status == 2), wait without burning retries
            if (protocolMode == ProtocolMode.FITSHOW && lastFitShowStatus == 2) {
                scheduleRoutineSpeedVerification(800L)
                return@Runnable
            }

            if (pendingRoutineSpeedRetriesLeft > 0) {
                pendingRoutineSpeedRetriesLeft--
                log("Aplicando velocidad de rutina: ${String.format(Locale.ROOT, "%.1f", target)} km/h")
                setSpeed(target, fromRoutine = true)
                scheduleRoutineSpeedVerification(1300L)
            } else {
                pendingRoutineTargetSpeed = null
            }
        }
        pendingRoutineSpeedRunnable = runnable
        mainHandler.postDelayed(runnable, delayMs)
    }

    fun cancelRoutineToManual() {
        cancelPendingRoutineRunnables()
        val name = activeRoutine?.name
        activeRoutine = null
        isRoutinePaused = false
        routineElapsedSeconds = 0
        triggeredRoutineStepIndices.clear()
        if (name != null) {
            log("Rutina '$name' cancelada → Modo manual")
        }
        if (runState != TreadmillRunState.STOPPED) {
            TreadmillForegroundService.update(appContext)
        }
    }

    private fun evaluateRoutineTick(routine: TreadmillRoutine) {
        for (i in routine.steps.indices) {
            val step = routine.steps[i]
            if (i !in triggeredRoutineStepIndices && routineElapsedSeconds >= step.atSeconds) {
                triggeredRoutineStepIndices.add(i)
                log("Rutina '${routine.name}' (${formatRoutineTime(step.atSeconds)}) → ${String.format(Locale.ROOT, "%.1f", step.speedKmh)} km/h")
                applyRoutineSpeedWithRetry(step.speedKmh, waitForStartCountdown = false)
            }
        }

        val autoStop = routine.autoStopSeconds
        if (autoStop != null && routineElapsedSeconds >= autoStop) {
            log("Rutina '${routine.name}' finalizada en ${formatRoutineTime(autoStop)} → STOP")
            stopTreadmill()
        }
    }

    fun getCurrentRoutineStepIndex(): Int {
        val routine = activeRoutine ?: return -1
        var currentIdx = -1
        for (i in routine.steps.indices) {
            if (routineElapsedSeconds >= routine.steps[i].atSeconds) {
                currentIdx = i
            }
        }
        return currentIdx
    }

    /**
     * Returns a short description of the next scheduled event in the active routine, e.g.:
     * "Próx: 5.0 km/h en 02:15" or "Parada auto en 04:10"
     */
    fun getNextRoutineEventSummary(): String? {
        val routine = activeRoutine ?: return null
        val nextStep = routine.steps.firstOrNull { it.atSeconds > routineElapsedSeconds }
        if (nextStep != null) {
            val remaining = (nextStep.atSeconds - routineElapsedSeconds).coerceAtLeast(0)
            return String.format(
                Locale.ROOT,
                "Próx: %.1f km/h en %02d:%02d",
                nextStep.speedKmh,
                remaining / 60,
                remaining % 60
            )
        }
        val autoStop = routine.autoStopSeconds
        if (autoStop != null && autoStop > routineElapsedSeconds) {
            val remaining = (autoStop - routineElapsedSeconds).coerceAtLeast(0)
            return String.format(
                Locale.ROOT,
                "Parada auto en %02d:%02d",
                remaining / 60,
                remaining % 60
            )
        }
        return "Último tramo en curso"
    }

    fun getDisplayElapsedSeconds(): Int {
        return when {
            activeRoutine != null -> routineElapsedSeconds
            elapsedSeconds > 0 -> elapsedSeconds
            else -> localSessionSeconds
        }
    }

    fun getEffectiveSpeedKmh(): Float {
        return if (currentSpeedKmh > 0f) currentSpeedKmh else targetSpeedKmh
    }

    // --- BLE Device Persistence & Scanning ---

    fun saveDeviceAsFavorite(address: String, rawName: String?) {
        val cleanName = if (rawName.isNullOrBlank() || rawName == "Sin nombre") {
            "Mi Cinta Toputure"
        } else {
            rawName
        }
        prefs.edit {
            putString("saved_mac", address)
            putString("saved_alias", cleanName)
        }
        savedAddress = address
        savedAlias = cleanName
        connectedDeviceName = cleanName
        log("Cinta guardada: $cleanName ($address)")
    }

    fun forgetSavedDevice() {
        prefs.edit {
            remove("saved_mac")
            remove("saved_alias")
        }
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
            @Suppress("DEPRECATION")
            bluetoothGatt = device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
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
        @Suppress("DEPRECATION")
        bluetoothGatt = device.device.connectGatt(appContext, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        mainHandler.removeCallbacks(pollRunnable)
        cancelPendingRoutineRunnables()
        cancelPendingPauseFallback()
        try {
            bluetoothGatt?.disconnect()
            bluetoothGatt?.close()
        } catch (_: Exception) {
        }
        bluetoothGatt = null
        writeCharacteristic = null
        isConnected = false
        connectionState = "Desconectado"
        if (runState != TreadmillRunState.STOPPED) {
            runState = TreadmillRunState.STOPPED
            activeRoutine = null
            isRoutinePaused = false
            TreadmillForegroundService.stop(appContext)
        }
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
                    mainHandler.removeCallbacks(sessionTickerRunnable)
                    cancelPendingRoutineRunnables()
                    cancelPendingPauseFallback()
                    isConnected = false
                    connectionState = "Desconectado"
                    writeCharacteristic = null
                    runState = TreadmillRunState.STOPPED
                    activeRoutine = null
                    isRoutinePaused = false
                    TreadmillForegroundService.stop(appContext)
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

                    if (cUuid.contains("fff2") || cUuid.contains("ffe2") || cUuid.contains("2ad9")) {
                        foundWrite = ch
                        if (cUuid.contains("2ad9")) {
                            mainHandler.post { protocolMode = ProtocolMode.FTMS }
                        }
                    } else if (foundWrite == null && canWrite && (sUuid.contains("fff0") || sUuid.contains("ffe0"))) {
                        foundWrite = ch
                    }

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
        // FitShow status frame: 02 51 <status> <speed_x10> <incline> <timeL> <timeH> <distL> <distH> ...
        if (bytes.size >= 5 && bytes[0] == 0x02.toByte() && (bytes[1] == 0x51.toByte() || bytes[1] == 0x53.toByte())) {
            val status = bytes[2].toInt() and 0xFF
            val prevStatus = lastFitShowStatus
            if (bytes[1] == 0x51.toByte()) {
                lastFitShowStatus = status
            }
            if (bytes.size >= 14 && bytes[1] == 0x51.toByte()) {
                val speedTenths = bytes[3].toInt() and 0xFF
                val timeSec = (bytes[5].toInt() and 0xFF) or ((bytes[6].toInt() and 0xFF) shl 8)
                val dist = (bytes[7].toInt() and 0xFF) or ((bytes[8].toInt() and 0xFF) shl 8)
                val withinStartGrace = (SystemClock.elapsedRealtime() - lastStartCommandMs) < 9000L

                mainHandler.post {
                    val reportedSpeed = speedTenths / 10f
                    lastReportedSpeedKmh = reportedSpeed
                    currentSpeedKmh = reportedSpeed
                    if (currentSpeedKmh > 0f && pendingRoutineTargetSpeed == null) {
                        targetSpeedKmh = currentSpeedKmh
                    }
                    elapsedSeconds = timeSec
                    distanceMeters = dist

                    when (status) {
                        3 -> { // Running
                            if (runState != TreadmillRunState.RUNNING) {
                                runState = TreadmillRunState.RUNNING
                                isRoutinePaused = false
                                ensureSessionTickerRunning()
                                TreadmillForegroundService.startOrUpdate(appContext)
                            }
                            // As soon as treadmill finishes 3-2-1 countdown and enters Running,
                            // trigger pending routine speed promptly!
                            val pending = pendingRoutineTargetSpeed
                            if (pending != null) {
                                if (kotlin.math.abs(reportedSpeed - pending) < 0.15f) {
                                    pendingRoutineTargetSpeed = null
                                    pendingRoutineSpeedRunnable?.let { mainHandler.removeCallbacks(it) }
                                } else if (prevStatus != 3) {
                                    scheduleRoutineSpeedVerification(delayMs = 350L)
                                }
                            }
                        }
                        10 -> { // 0x0A Paused
                            cancelPendingPauseFallback()
                            if (runState != TreadmillRunState.PAUSED) {
                                runState = TreadmillRunState.PAUSED
                                if (activeRoutine != null) isRoutinePaused = true
                                TreadmillForegroundService.startOrUpdate(appContext)
                            }
                        }
                        0, 1 -> { // Standby / Stopped
                            if (!withinStartGrace && runState == TreadmillRunState.RUNNING) {
                                // Treadmill was stopped externally (e.g. physical remote or safety key)
                                cancelPendingRoutineRunnables()
                                runState = TreadmillRunState.STOPPED
                                activeRoutine = null
                                isRoutinePaused = false
                                mainHandler.removeCallbacks(sessionTickerRunnable)
                                TreadmillForegroundService.stop(appContext)
                            }
                        }
                    }
                }
                return
            } else if (bytes[1] == 0x51.toByte() && status == 0) {
                mainHandler.post {
                    lastReportedSpeedKmh = 0f
                    currentSpeedKmh = 0f
                }
            }
        }
        log("RX [${shortUuid(uuid.toString())}]: $hex")
    }

    // --- Treadmill Control Commands ---

    fun startTreadmill(keepRoutine: Boolean = false) {
        cancelPendingPauseFallback()
        val wasPaused = runState == TreadmillRunState.PAUSED
        lastStartCommandMs = SystemClock.elapsedRealtime()

        if (!keepRoutine && !wasPaused) {
            localSessionSeconds = 0
        }

        when (protocolMode) {
            ProtocolMode.FITSHOW -> {
                // FitShow SYS_CONTROL_START / RESUME (0x53 0x01)
                sendFitShowPayload(byteArrayOf(0x53, 0x01, 0x00, 0x00, 0x00, 0x00, 0x00))
                mainHandler.post {
                    if (currentSpeedKmh == 0f && !wasPaused && !keepRoutine) {
                        targetSpeedKmh = 1.5f
                    }
                }
            }
            ProtocolMode.FTMS -> {
                // FTMS Request Control (0x00) then Start/Resume (0x07)
                sendRawBytes(byteArrayOf(0x00))
                mainHandler.postDelayed({ sendRawBytes(byteArrayOf(0x07)) }, 250L)
            }
            ProtocolMode.CUSTOM -> sendHexString(customStartHex)
        }

        mainHandler.post {
            runState = TreadmillRunState.RUNNING
            if (activeRoutine != null) {
                isRoutinePaused = false
            }
            ensureSessionTickerRunning()
            TreadmillForegroundService.startOrUpdate(appContext)
        }
    }

    fun pauseTreadmill() {
        cancelPendingPauseFallback()
        val current = getEffectiveSpeedKmh()
        if (current > 0f) {
            speedBeforePause = current
        }

        when (protocolMode) {
            ProtocolMode.FITSHOW -> {
                // Native FitShow Pause: 02 53 0A 59 03
                sendFitShowPayload(byteArrayOf(0x53, 0x0A))
                // Some FitShow firmwares use 0x53 0x06 for Pause instead of 0x53 0x0A.
                // If status doesn't acknowledge pause/decelerating within 500ms, try 0x53 0x06.
                val fallback = Runnable {
                    if (runState == TreadmillRunState.PAUSED &&
                        lastFitShowStatus != 10 && lastFitShowStatus != 4
                    ) {
                        log("Probando pausa alternativa FitShow (0x53 0x06)...")
                        sendFitShowPayload(byteArrayOf(0x53, 0x06))
                    }
                }
                pendingPauseFallbackRunnable = fallback
                mainHandler.postDelayed(fallback, 500L)
            }
            ProtocolMode.FTMS -> {
                // FTMS Pause (0x08, 0x02)
                sendRawBytes(byteArrayOf(0x08, 0x02))
            }
            ProtocolMode.CUSTOM -> sendHexString(customPauseHex)
        }

        mainHandler.post {
            runState = TreadmillRunState.PAUSED
            if (activeRoutine != null) {
                isRoutinePaused = true
            }
            TreadmillForegroundService.startOrUpdate(appContext)
        }
    }

    fun resumeTreadmill() {
        if (runState == TreadmillRunState.PAUSED) {
            val routine = activeRoutine
            val currentStepIdx = getCurrentRoutineStepIndex()
            val expectedRoutineSpeed = if (routine != null && currentStepIdx in routine.steps.indices) {
                routine.steps[currentStepIdx].speedKmh
            } else {
                null
            }
            startTreadmill(keepRoutine = true)
            if (expectedRoutineSpeed != null) {
                applyRoutineSpeedWithRetry(expectedRoutineSpeed, waitForStartCountdown = true)
            }
        } else {
            startTreadmill(keepRoutine = activeRoutine != null)
        }
    }

    fun togglePauseResume() {
        when (runState) {
            TreadmillRunState.RUNNING -> pauseTreadmill()
            TreadmillRunState.PAUSED -> resumeTreadmill()
            TreadmillRunState.STOPPED -> startTreadmill()
        }
    }

    fun stopTreadmill() {
        cancelPendingPauseFallback()
        cancelPendingRoutineRunnables()
        mainHandler.removeCallbacks(sessionTickerRunnable)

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

        mainHandler.post {
            activeRoutine = null
            isRoutinePaused = false
            routineElapsedSeconds = 0
            triggeredRoutineStepIndices.clear()
            localSessionSeconds = 0
            runState = TreadmillRunState.STOPPED
            currentSpeedKmh = 0f
            TreadmillForegroundService.stop(appContext)
        }
    }

    fun setSpeed(kmh: Float, fromRoutine: Boolean = false) {
        if (!fromRoutine && activeRoutine != null) {
            cancelRoutineToManual()
        }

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

        if (runState != TreadmillRunState.STOPPED) {
            TreadmillForegroundService.update(appContext)
        }
    }

    fun adjustSpeed(deltaKmh: Float, fromRoutine: Boolean = false) {
        if (!fromRoutine && activeRoutine != null) {
            cancelRoutineToManual()
        }
        if (protocolMode == ProtocolMode.CUSTOM) {
            val hexToUse = if (deltaKmh > 0) customSpeedUpHex else customSpeedDownHex
            if (hexToUse.isNotBlank()) {
                sendHexString(hexToUse)
                return
            }
        }
        val base = if (currentSpeedKmh > 0f) currentSpeedKmh else targetSpeedKmh
        setSpeed(base + deltaKmh, fromRoutine = fromRoutine)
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
    fun sendRawBytes(bytes: ByteArray, silentLog: Boolean = false, retryCount: Int = 0) {
        val gatt = bluetoothGatt
        val ch = writeCharacteristic
        if (gatt == null || ch == null) {
            if (!silentLog) log("No conectado a característica de escritura")
            return
        }

        // Delay heartbeat poll slightly whenever sending a control command to avoid GATT busy collisions
        if (!silentLog && protocolMode == ProtocolMode.FITSHOW) {
            mainHandler.removeCallbacks(pollRunnable)
            mainHandler.postDelayed(pollRunnable, 1100L)
        }

        val writeType = if ((ch.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val writeAccepted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(ch, bytes, writeType) == android.bluetooth.BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            ch.writeType = writeType
            @Suppress("DEPRECATION")
            ch.value = bytes
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(ch)
        }

        if (!writeAccepted && !silentLog && retryCount < 3) {
            mainHandler.postDelayed({
                sendRawBytes(bytes, silentLog = false, retryCount = retryCount + 1)
            }, 200L)
            return
        }

        if (!silentLog) {
            log("TX: ${bytes.toHexString()}")
        }
    }

    private fun ensureSessionTickerRunning() {
        mainHandler.removeCallbacks(sessionTickerRunnable)
        mainHandler.postDelayed(sessionTickerRunnable, 1000L)
    }

    private fun cancelPendingPauseFallback() {
        pendingPauseFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingPauseFallbackRunnable = null
    }

    private fun cancelPendingRoutineRunnables() {
        pendingRoutineSpeedRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRoutineSpeedRunnable = null
        pendingRoutineTargetSpeed = null
        pendingRoutineSpeedRetriesLeft = 0
    }

    private fun shortUuid(uuid: String): String =
        if (uuid.startsWith("0000") && uuid.length >= 8) "0x${uuid.substring(4, 8).uppercase()}" else uuid

    private fun ByteArray.toHexString(): String =
        joinToString(" ") { String.format(Locale.ROOT, "%02X", it) }
}
