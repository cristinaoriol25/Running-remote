package com.example.running_remote

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

@Composable
fun RoutinesScreen(
    controller: TreadmillBleController,
    onSwitchToManualTab: () -> Unit,
    modifier: Modifier = Modifier
) {
    var editingRoutine by remember { mutableStateOf<TreadmillRoutine?>(null) }
    var showEditorDialog by remember { mutableStateOf(false) }

    val activeRoutine = controller.activeRoutine

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (activeRoutine != null) {
            ActiveRoutineCard(
                controller = controller,
                routine = activeRoutine,
                onCancelToManual = {
                    controller.cancelRoutineToManual()
                    onSwitchToManualTab()
                }
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Text(
                    text = "Mis Rutinas",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Cambia la velocidad automáticamente según el minuto",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
            Button(
                onClick = {
                    editingRoutine = null
                    showEditorDialog = true
                },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF38BDF8),
                    contentColor = Color(0xFF0F172A)
                ),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
            ) {
                Text("+ Nueva", fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
            }
        }

        if (controller.routines.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
            ) {
                Text(
                    text = "Todavía no tienes rutinas. Pulsa '+ Nueva' para crear tu primera rutina por minutos.",
                    color = Color(0xFF94A3B8),
                    fontSize = 14.sp,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(bottom = 16.dp)
            ) {
                items(controller.routines, key = { it.id }) { routine ->
                    val isThisActive = activeRoutine?.id == routine.id
                    RoutineItemCard(
                        routine = routine,
                        isRunningThis = isThisActive,
                        isConnected = controller.isConnected,
                        onStart = { controller.startRoutine(routine) },
                        onEdit = {
                            editingRoutine = routine
                            showEditorDialog = true
                        },
                        onDelete = { controller.deleteRoutine(routine.id) }
                    )
                }
            }
        }
    }

    if (showEditorDialog) {
        RoutineEditorDialog(
            initialRoutine = editingRoutine,
            onDismiss = { showEditorDialog = false },
            onSave = { saved ->
                controller.saveRoutine(saved)
                showEditorDialog = false
            }
        )
    }
}

@Composable
private fun ActiveRoutineCard(
    controller: TreadmillBleController,
    routine: TreadmillRoutine,
    onCancelToManual: () -> Unit
) {
    val isPaused = controller.runState == TreadmillRunState.PAUSED || controller.isRoutinePaused
    val elapsed = controller.routineElapsedSeconds
    val currentStepIndex = controller.getCurrentRoutineStepIndex()
    val nextSummary = controller.getNextRoutineEventSummary()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.5.dp,
                color = if (isPaused) Color(0xFFF59E0B) else Color(0xFF4ADE80),
                shape = RoundedCornerShape(24.dp)
            ),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = routine.name,
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    if (nextSummary != null) {
                        Text(
                            text = nextSummary,
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (isPaused) Color(0xFF78350F) else Color(0xFF14532D))
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (isPaused) "PAUSADA" else "EN CURSO",
                        color = if (isPaused) Color(0xFFFBBF24) else Color(0xFF4ADE80),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF090D16))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("TIEMPO", color = Color(0xFF64748B), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = String.format(Locale.ROOT, "%02d:%02d", elapsed / 60, elapsed % 60),
                        color = Color.White,
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text("VELOCIDAD", color = Color(0xFF64748B), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = String.format(Locale.ROOT, "%.1f km/h", controller.getEffectiveSpeedKmh()),
                        color = if (isPaused) Color(0xFFFBBF24) else Color(0xFF4ADE80),
                        fontSize = 26.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            // Timeline chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                routine.steps.forEachIndexed { idx, step ->
                    val isCurrent = idx == currentStepIndex
                    val isDone = idx < currentStepIndex
                    val bgColor = when {
                        isCurrent -> Color(0xFF16A34A)
                        isDone -> Color(0xFF0F172A)
                        else -> Color(0xFF334155)
                    }
                    val txtColor = when {
                        isCurrent -> Color.White
                        isDone -> Color(0xFF64748B)
                        else -> Color(0xFFE2E8F0)
                    }
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(bgColor)
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Min ${step.minute} → ${String.format(Locale.ROOT, "%.1f", step.speedKmh)}",
                            color = txtColor,
                            fontSize = 11.sp,
                            fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
                routine.autoStopMinute?.let { endMin ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0xFF450A0A))
                            .padding(horizontal = 10.dp, vertical = 5.dp)
                    ) {
                        Text(
                            text = "Fin $endMin'",
                            color = Color(0xFFFCA5A5),
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            // Controls: Pause/Resume, Cancel to Manual, Stop
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = { controller.togglePauseResume() },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isPaused) Color(0xFF16A34A) else Color(0xFFD97706)
                    ),
                    contentPadding = PaddingValues(vertical = 10.dp)
                ) {
                    Text(
                        text = if (isPaused) "REANUDAR" else "PAUSA",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                FilledTonalButton(
                    onClick = onCancelToManual,
                    modifier = Modifier.weight(1.1f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = Color(0xFF334155),
                        contentColor = Color.White
                    ),
                    contentPadding = PaddingValues(vertical = 10.dp)
                ) {
                    Text(
                        text = "A Manual",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                Button(
                    onClick = { controller.stopTreadmill() },
                    modifier = Modifier.weight(0.8f),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                    contentPadding = PaddingValues(vertical = 10.dp)
                ) {
                    Text(
                        text = "STOP",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }
            }
        }
    }
}

@Composable
private fun RoutineItemCard(
    routine: TreadmillRoutine,
    isRunningThis: Boolean,
    isConnected: Boolean,
    onStart: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                color = if (isRunningThis) Color(0xFF4ADE80) else Color(0xFF334155),
                shape = RoundedCornerShape(20.dp)
            ),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = routine.name,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                routine.autoStopMinute?.let { stopMin ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0F172A))
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "Stop min $stopMin",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                }
            }

            // Compact step preview
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                routine.steps.forEach { step ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color(0xFF0F172A))
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "${step.minute}' → ${String.format(Locale.ROOT, "%.1f", step.speedKmh)} km/h",
                            color = Color(0xFF38BDF8),
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onStart,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isRunningThis) Color(0xFF334155) else Color(0xFF16A34A)
                    ),
                    contentPadding = PaddingValues(vertical = 8.dp)
                ) {
                    Text(
                        text = when {
                            isRunningThis -> "Reiniciar rutina"
                            !isConnected -> "Iniciar (sin cinta)"
                            else -> "▶ Iniciar rutina"
                        },
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }

                TextButton(onClick = onEdit) {
                    Text("Editar", color = Color(0xFF94A3B8), fontSize = 13.sp)
                }
                TextButton(onClick = onDelete) {
                    Text("Borrar", color = Color(0xFFF87171), fontSize = 13.sp)
                }
            }
        }
    }
}

private data class EditableStep(
    val id: String = UUID.randomUUID().toString(),
    val minuteText: String,
    val speedKmh: Float
)

@Composable
private fun RoutineEditorDialog(
    initialRoutine: TreadmillRoutine?,
    onDismiss: () -> Unit,
    onSave: (TreadmillRoutine) -> Unit
) {
    var name by remember { mutableStateOf(initialRoutine?.name ?: "") }
    val steps = remember {
        mutableStateListOf<EditableStep>().apply {
            val existing = initialRoutine?.steps
            if (!existing.isNullOrEmpty()) {
                existing.forEach {
                    add(EditableStep(minuteText = it.minute.toString(), speedKmh = it.speedKmh))
                }
            } else {
                add(EditableStep(minuteText = "0", speedKmh = 3.0f))
                add(EditableStep(minuteText = "8", speedKmh = 5.0f))
                add(EditableStep(minuteText = "15", speedKmh = 3.0f))
            }
        }
    }
    var enableAutoStop by remember { mutableStateOf(initialRoutine?.autoStopMinute != null) }
    var autoStopText by remember {
        mutableStateOf((initialRoutine?.autoStopMinute ?: 20).toString())
    }
    var validationError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (initialRoutine == null) "Nueva Rutina" else "Editar Rutina",
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = {
                        name = it
                        validationError = null
                    },
                    label = { Text("Nombre de la rutina") },
                    placeholder = { Text("Ej: Intervalos mañana") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "Cambios de velocidad por minuto",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                steps.forEachIndexed { index, step ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F172A))
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        OutlinedTextField(
                            value = step.minuteText,
                            onValueChange = { input ->
                                val digits = input.filter { it.isDigit() }.take(3)
                                steps[index] = step.copy(minuteText = digits)
                                validationError = null
                            },
                            label = { Text("Min", fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.width(66.dp)
                        )

                        Spacer(modifier = Modifier.weight(1f))

                        // Speed stepper (- / value / +)
                        FilledTonalButton(
                            onClick = {
                                val next = ((step.speedKmh - 0.5f) * 10f).roundToInt() / 10f
                                steps[index] = step.copy(speedKmh = next.coerceIn(0.5f, 12.0f))
                            },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .width(32.dp)
                                .height(32.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("−", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }

                        Text(
                            text = String.format(Locale.ROOT, "%.1f", step.speedKmh),
                            color = Color(0xFF4ADE80),
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                            modifier = Modifier.width(36.dp)
                        )

                        FilledTonalButton(
                            onClick = {
                                val next = ((step.speedKmh + 0.5f) * 10f).roundToInt() / 10f
                                steps[index] = step.copy(speedKmh = next.coerceIn(0.5f, 12.0f))
                            },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier
                                .width(32.dp)
                                .height(32.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text("+", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }

                        if (steps.size > 1) {
                            TextButton(
                                onClick = { steps.removeAt(index) },
                                contentPadding = PaddingValues(0.dp),
                                modifier = Modifier.width(26.dp)
                            ) {
                                Text("✕", color = Color(0xFFF87171), fontSize = 14.sp)
                            }
                        }
                    }
                }

                OutlinedButton(
                    onClick = {
                        val lastMin = steps.mapNotNull { it.minuteText.toIntOrNull() }.maxOrNull() ?: 0
                        steps.add(EditableStep(minuteText = (lastMin + 5).toString(), speedKmh = 3.0f))
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text("+ Añadir cambio de velocidad", color = Color(0xFF38BDF8))
                }

                HorizontalDivider(color = Color(0xFF334155))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Parada automática", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text("Detiene la cinta al llegar al minuto final", color = Color(0xFF94A3B8), fontSize = 11.sp)
                    }
                    Switch(
                        checked = enableAutoStop,
                        onCheckedChange = { enableAutoStop = it }
                    )
                }

                if (enableAutoStop) {
                    OutlinedTextField(
                        value = autoStopText,
                        onValueChange = { autoStopText = it.filter { ch -> ch.isDigit() }.take(3) },
                        label = { Text("Parar en el minuto") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                validationError?.let { err ->
                    Text(err, color = Color(0xFFF87171), fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val parsedSteps = steps.mapNotNull { s ->
                        val min = s.minuteText.toIntOrNull() ?: return@mapNotNull null
                        RoutineStep(minute = min, speedKmh = s.speedKmh)
                    }.sortedBy { it.minute }

                    if (parsedSteps.isEmpty()) {
                        validationError = "Añade al menos un cambio con un minuto válido."
                        return@Button
                    }

                    val autoStopMin = if (enableAutoStop) {
                        val parsed = autoStopText.toIntOrNull()
                        if (parsed == null || parsed <= 0) {
                            validationError = "Indica un minuto válido (> 0) para la parada automática."
                            return@Button
                        }
                        parsed
                    } else {
                        null
                    }

                    onSave(
                        TreadmillRoutine(
                            id = initialRoutine?.id ?: UUID.randomUUID().toString(),
                            name = name.trim().ifEmpty { "Rutina ${parsedSteps.first().speedKmh} km/h" },
                            steps = parsedSteps,
                            autoStopMinute = autoStopMin
                        )
                    )
                }
            ) {
                Text("Guardar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancelar")
            }
        }
    )
}
