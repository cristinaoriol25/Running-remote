package com.example.running_remote

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
                TreadmillAppRoot()
            }
        }
    }
}

@Composable
fun TreadmillAppRoot() {
    val context = LocalContext.current
    val controller = remember { TreadmillManager.get(context) }

    var selectedTab by remember { mutableIntStateOf(0) } // 0 = Mando, 1 = Rutinas
    var showDevicePicker by remember { mutableStateOf(false) }
    var showCustomHexDialog by remember { mutableStateOf(false) }
    var showLogs by remember { mutableStateOf(false) }

    val blePermissions = remember {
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

    val allRuntimePermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            blePermissions + Manifest.permission.POST_NOTIFICATIONS
        } else {
            blePermissions
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val hasBle = blePermissions.all { perm ->
            result[perm] == true ||
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        if (hasBle) {
            if (!controller.autoConnectIfSaved()) {
                showDevicePicker = true
                controller.startScan()
            }
        } else {
            controller.log("Permisos Bluetooth denegados")
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted && controller.runState != TreadmillRunState.STOPPED) {
            TreadmillForegroundService.startOrUpdate(context)
        }
    }

    // Auto-connect to saved treadmill and request notification permission on Android 13+
    LaunchedEffect(Unit) {
        val hasBle = blePermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (hasBle && controller.savedAddress != null && !controller.isConnected) {
            controller.autoConnectIfSaved()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val hasNotif = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!hasNotif) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = Color(0xFF0F172A),
        bottomBar = {
            NavigationBar(
                containerColor = Color(0xFF1E293B),
                contentColor = Color.White
            ) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Text("🎛️", fontSize = 18.sp) },
                    label = { Text("Mando", fontWeight = FontWeight.SemiBold) },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF4ADE80),
                        selectedTextColor = Color(0xFF4ADE80),
                        unselectedTextColor = Color(0xFF94A3B8),
                        indicatorColor = Color(0xFF0F172A)
                    )
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = {
                        Box {
                            Text("⏱️", fontSize = 18.sp)
                            if (controller.activeRoutine != null) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .align(Alignment.TopEnd)
                                        .clip(CircleShape)
                                        .background(
                                            if (controller.runState == TreadmillRunState.PAUSED) {
                                                Color(0xFFF59E0B)
                                            } else {
                                                Color(0xFF4ADE80)
                                            }
                                        )
                                )
                            }
                        }
                    },
                    label = {
                        Text(
                            text = if (controller.activeRoutine != null) "Rutinas • ON" else "Rutinas",
                            fontWeight = FontWeight.SemiBold
                        )
                    },
                    colors = NavigationBarItemDefaults.colors(
                        selectedIconColor = Color(0xFF38BDF8),
                        selectedTextColor = Color(0xFF38BDF8),
                        unselectedTextColor = Color(0xFF94A3B8),
                        indicatorColor = Color(0xFF0F172A)
                    )
                )
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            // Shared Top Header & Connection Pill
            TopConnectionHeader(
                controller = controller,
                showLogs = showLogs,
                onConnectClick = {
                    val hasBle = blePermissions.all {
                        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
                    }
                    if (hasBle) {
                        showDevicePicker = true
                        controller.startScan()
                    } else {
                        permissionLauncher.launch(allRuntimePermissions)
                    }
                },
                onOpenProtocol = { showCustomHexDialog = true },
                onToggleLogs = { showLogs = !showLogs }
            )

            if (selectedTab == 0) {
                ManualRemoteContent(
                    controller = controller,
                    showLogs = showLogs,
                    onOpenRoutinesTab = { selectedTab = 1 },
                    modifier = Modifier.weight(1f)
                )
            } else {
                RoutinesScreen(
                    controller = controller,
                    onSwitchToManualTab = { selectedTab = 0 },
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showDevicePicker) {
        BleScannerDialog(
            controller = controller,
            onDismiss = {
                controller.stopScan()
                showDevicePicker = false
            }
        )
    }

    if (showCustomHexDialog) {
        ProtocolDialog(
            controller = controller,
            onDismiss = { showCustomHexDialog = false }
        )
    }
}

@Composable
private fun TopConnectionHeader(
    controller: TreadmillBleController,
    showLogs: Boolean,
    onConnectClick: () -> Unit,
    onOpenProtocol: () -> Unit,
    onToggleLogs: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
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
                    .clickable(onClick = onConnectClick)
                    .padding(horizontal = 12.dp, vertical = 7.dp)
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
                        controller.savedAddress != null -> controller.savedAlias
                        else -> "Buscar Cinta BLE"
                    },
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (!controller.isConnected && controller.savedAddress != null) {
                    TextButton(
                        onClick = { controller.autoConnectIfSaved() },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) {
                        Text("Reconectar", color = Color(0xFF4ADE80), fontSize = 12.sp)
                    }
                }
                TextButton(
                    onClick = onOpenProtocol,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text("Protocolo", color = Color(0xFF38BDF8), fontSize = 12.sp)
                }
                TextButton(
                    onClick = onToggleLogs,
                    contentPadding = PaddingValues(horizontal = 8.dp)
                ) {
                    Text(if (showLogs) "Ocultar" else "Log", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
            }
        }

        Text(
            text = controller.connectionState,
            color = Color(0xFF64748B),
            fontSize = 11.sp
        )
    }
}

@Composable
private fun ManualRemoteContent(
    controller: TreadmillBleController,
    showLogs: Boolean,
    onOpenRoutinesTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    val activeRoutine = controller.activeRoutine
    val isPaused = controller.runState == TreadmillRunState.PAUSED
    val isRunning = controller.runState == TreadmillRunState.RUNNING

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Active Routine Banner (if running a routine while viewing Mando)
        if (activeRoutine != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF1E293B))
                    .border(
                        1.dp,
                        if (isPaused) Color(0xFFF59E0B) else Color(0xFF38BDF8),
                        RoundedCornerShape(16.dp)
                    )
                    .clickable(onClick = onOpenRoutinesTab)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Rutina: ${activeRoutine.name}",
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = controller.getNextRoutineEventSummary() ?: "Activa",
                        color = Color(0xFF38BDF8),
                        fontSize = 11.sp
                    )
                }
                TextButton(
                    onClick = { controller.cancelRoutineToManual() },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("A Manual", color = Color(0xFFFBBF24), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        } else {
            Spacer(modifier = Modifier.height(2.dp))
        }

        // Physical Remote Control Body
        Card(
            modifier = Modifier
                .width(316.dp)
                .border(2.dp, Color(0xFF334155), RoundedCornerShape(42.dp)),
            shape = RoundedCornerShape(42.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            elevation = CardDefaults.cardElevation(defaultElevation = 12.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // LED Display Window
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xFF090D16))
                        .border(
                            1.dp,
                            when {
                                isPaused -> Color(0xFFF59E0B)
                                isRunning -> Color(0xFF22C55E)
                                else -> Color(0xFF334155)
                            },
                            RoundedCornerShape(24.dp)
                        )
                        .padding(vertical = 14.dp, horizontal = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = when (controller.runState) {
                            TreadmillRunState.RUNNING -> "● EN MARCHA"
                            TreadmillRunState.PAUSED -> "⏸ EN PAUSA"
                            TreadmillRunState.STOPPED -> "LISTA"
                        },
                        color = when (controller.runState) {
                            TreadmillRunState.RUNNING -> Color(0xFF4ADE80)
                            TreadmillRunState.PAUSED -> Color(0xFFFBBF24)
                            TreadmillRunState.STOPPED -> Color(0xFF64748B)
                        },
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.5.sp
                    )

                    Text(
                        text = String.format(Locale.ROOT, "%.1f", controller.getEffectiveSpeedKmh()),
                        color = if (isPaused) Color(0xFFFBBF24) else Color(0xFF4ADE80),
                        fontSize = 46.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                    Text(
                        text = "KM / H",
                        color = Color(0xFF64748B),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 2.sp
                    )

                    val displayTime = controller.getDisplayElapsedSeconds()
                    if (displayTime > 0 || controller.distanceMeters > 0) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceEvenly
                        ) {
                            Text(
                                text = String.format(Locale.ROOT, "%02d:%02d", displayTime / 60, displayTime % 60),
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
                        .height(58.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                ) {
                    Text("+", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
                }

                // Center START / PAUSA / STOP Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            if (isPaused) controller.resumeTreadmill() else controller.startTreadmill()
                        },
                        modifier = Modifier
                            .weight(1f)
                            .height(68.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF16A34A)),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("▶", fontSize = 16.sp, color = Color.White)
                            Text(
                                text = if (isPaused) "SEGUIR" else "START",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                    }

                    Button(
                        onClick = { controller.pauseTreadmill() },
                        modifier = Modifier
                            .weight(1f)
                            .height(68.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isPaused) Color(0xFFB45309) else Color(0xFFD97706)
                        ),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("⏸", fontSize = 16.sp, color = Color.White)
                            Text(
                                text = "PAUSA",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                    }

                    Button(
                        onClick = { controller.stopTreadmill() },
                        modifier = Modifier
                            .weight(1f)
                            .height(68.dp),
                        shape = RoundedCornerShape(20.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("⏹", fontSize = 16.sp, color = Color.White)
                            Text(
                                text = "STOP",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = Color.White
                            )
                        }
                    }
                }

                // Speed - Button
                Button(
                    onClick = { controller.adjustSpeed(-0.5f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp),
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF334155))
                ) {
                    Text("−", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = Color.White)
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
                            contentPadding = PaddingValues(vertical = 8.dp)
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
                    .height(125.dp),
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
                text = "Al dar a START aparece el mando en la pantalla bloqueada hasta pulsar STOP",
                color = Color(0xFF64748B),
                fontSize = 11.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun BleScannerDialog(
    controller: TreadmillBleController,
    onDismiss: () -> Unit
) {
    val displayedDevices = remember(
        controller.scannedDevices.size,
        controller.onlyShowTreadmills,
        controller.scannedDevices.toList()
    ) {
        val all = controller.scannedDevices.toList()
        val filtered = if (controller.onlyShowTreadmills) {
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
        onDismissRequest = onDismiss,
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
                                        onDismiss()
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
                TextButton(onClick = { controller.forgetSavedDevice() }) {
                    Text("Olvidar guardada", color = Color(0xFFF87171))
                }
            }
            TextButton(onClick = onDismiss) {
                Text("Cerrar")
            }
        }
    )
}

@Composable
private fun ProtocolDialog(
    controller: TreadmillBleController,
    onDismiss: () -> Unit
) {
    var manualHex by remember { mutableStateOf("02 53 0A 59 03") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Protocolo BLE y Comandos Hex", fontSize = 17.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                        value = controller.customPauseHex,
                        onValueChange = { controller.customPauseHex = it },
                        label = { Text("Hex PAUSE") },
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
            TextButton(onClick = onDismiss) {
                Text("Listo")
            }
        }
    )
}
