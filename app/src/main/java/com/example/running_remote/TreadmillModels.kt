package com.example.running_remote

import android.bluetooth.BluetoothDevice
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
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
    val minute: Int,
    val speedKmh: Float
)

data class TreadmillRoutine(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val steps: List<RoutineStep>,
    val autoStopMinute: Int? = null
)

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
                val autoStop = if (obj.has("autoStopMinute") && !obj.isNull("autoStopMinute")) {
                    obj.getInt("autoStopMinute")
                } else {
                    null
                }
                val stepsArray = obj.optJSONArray("steps") ?: JSONArray()
                val steps = mutableListOf<RoutineStep>()
                for (j in 0 until stepsArray.length()) {
                    val s = stepsArray.getJSONObject(j)
                    steps.add(
                        RoutineStep(
                            minute = s.optInt("minute", 0),
                            speedKmh = s.optDouble("speedKmh", 2.0).toFloat()
                        )
                    )
                }
                result.add(
                    TreadmillRoutine(
                        id = id,
                        name = name,
                        steps = steps.sortedBy { it.minute },
                        autoStopMinute = autoStop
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
            if (routine.autoStopMinute != null) {
                obj.put("autoStopMinute", routine.autoStopMinute)
            } else {
                obj.put("autoStopMinute", JSONObject.NULL)
            }
            val stepsArray = JSONArray()
            for (step in routine.steps.sortedBy { it.minute }) {
                val s = JSONObject()
                s.put("minute", step.minute)
                s.put("speedKmh", step.speedKmh.toDouble())
                stepsArray.put(s)
            }
            obj.put("steps", stepsArray)
            array.put(obj)
        }
        prefs.edit().putString(KEY_ROUTINES, array.toString()).apply()
    }

    private fun defaultRoutines(): List<TreadmillRoutine> = listOf(
        TreadmillRoutine(
            name = "Intervalos 20 min",
            steps = listOf(
                RoutineStep(minute = 0, speedKmh = 3.0f),
                RoutineStep(minute = 5, speedKmh = 5.0f),
                RoutineStep(minute = 12, speedKmh = 3.5f),
                RoutineStep(minute = 16, speedKmh = 2.5f)
            ),
            autoStopMinute = 20
        ),
        TreadmillRoutine(
            name = "Caminata progresiva 30 min",
            steps = listOf(
                RoutineStep(minute = 0, speedKmh = 2.5f),
                RoutineStep(minute = 8, speedKmh = 4.0f),
                RoutineStep(minute = 15, speedKmh = 5.0f),
                RoutineStep(minute = 25, speedKmh = 3.0f)
            ),
            autoStopMinute = 30
        )
    )
}
