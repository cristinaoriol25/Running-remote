package com.example.running_remote

import android.bluetooth.BluetoothDevice
import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.UUID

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

enum class TreadmillRunState {
    STOPPED,
    RUNNING,
    PAUSED
}

data class RoutineStep(
    val atSeconds: Int,
    val speedKmh: Float
) {
    val minutesPart: Int get() = atSeconds / 60
    val secondsPart: Int get() = atSeconds % 60
}

data class TreadmillRoutine(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val steps: List<RoutineStep>,
    val autoStopSeconds: Int? = null
)

fun formatRoutineTime(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    return String.format(Locale.ROOT, "%02d:%02d", safe / 60, safe % 60)
}

object RoutineStorage {
    private const val KEY_ROUTINES = "saved_routines_json"

    fun load(prefs: SharedPreferences): List<TreadmillRoutine> {
        val raw = prefs.getString(KEY_ROUTINES, null)
        if (raw.isNullOrBlank()) {
            val defaults = defaultRoutines()
            save(prefs, defaults)
            return defaults
        }
        return try {
            val array = JSONArray(raw)
            val result = mutableListOf<TreadmillRoutine>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val id = obj.optString("id", UUID.randomUUID().toString())
                val name = obj.optString("name", "Rutina")

                // Backwards compatible with older autoStopMinute field
                val autoStopSec = when {
                    obj.has("autoStopSeconds") && !obj.isNull("autoStopSeconds") ->
                        obj.getInt("autoStopSeconds")
                    obj.has("autoStopMinute") && !obj.isNull("autoStopMinute") ->
                        obj.getInt("autoStopMinute") * 60
                    else -> null
                }

                val stepsArray = obj.optJSONArray("steps") ?: JSONArray()
                val steps = mutableListOf<RoutineStep>()
                for (j in 0 until stepsArray.length()) {
                    val s = stepsArray.getJSONObject(j)
                    // Backwards compatible with older minute field
                    val atSec = if (s.has("atSeconds")) {
                        s.optInt("atSeconds", 0)
                    } else {
                        s.optInt("minute", 0) * 60
                    }
                    steps.add(
                        RoutineStep(
                            atSeconds = atSec.coerceAtLeast(0),
                            speedKmh = s.optDouble("speedKmh", 2.0).toFloat()
                        )
                    )
                }
                result.add(
                    TreadmillRoutine(
                        id = id,
                        name = name,
                        steps = steps.sortedBy { it.atSeconds },
                        autoStopSeconds = autoStopSec
                    )
                )
            }
            result
        } catch (_: Exception) {
            defaultRoutines()
        }
    }

    fun save(prefs: SharedPreferences, routines: List<TreadmillRoutine>) {
        val array = JSONArray()
        for (routine in routines) {
            val obj = JSONObject()
            obj.put("id", routine.id)
            obj.put("name", routine.name)
            if (routine.autoStopSeconds != null) {
                obj.put("autoStopSeconds", routine.autoStopSeconds)
            } else {
                obj.put("autoStopSeconds", JSONObject.NULL)
            }
            val stepsArray = JSONArray()
            for (step in routine.steps.sortedBy { it.atSeconds }) {
                val s = JSONObject()
                s.put("atSeconds", step.atSeconds)
                s.put("speedKmh", step.speedKmh.toDouble())
                stepsArray.put(s)
            }
            obj.put("steps", stepsArray)
            array.put(obj)
        }
        prefs.edit { putString(KEY_ROUTINES, array.toString()) }
    }

    private fun defaultRoutines(): List<TreadmillRoutine> = listOf(
        TreadmillRoutine(
            name = "Intervalos 20 min",
            steps = listOf(
                RoutineStep(atSeconds = 0, speedKmh = 3.0f),
                RoutineStep(atSeconds = 5 * 60, speedKmh = 5.0f),
                RoutineStep(atSeconds = 12 * 60, speedKmh = 3.5f),
                RoutineStep(atSeconds = 16 * 60, speedKmh = 2.5f)
            ),
            autoStopSeconds = 20 * 60
        ),
        TreadmillRoutine(
            name = "Caminata progresiva 30 min",
            steps = listOf(
                RoutineStep(atSeconds = 0, speedKmh = 2.5f),
                RoutineStep(atSeconds = 8 * 60, speedKmh = 4.0f),
                RoutineStep(atSeconds = 15 * 60, speedKmh = 5.0f),
                RoutineStep(atSeconds = 25 * 60, speedKmh = 3.0f)
            ),
            autoStopSeconds = 30 * 60
        )
    )
}
