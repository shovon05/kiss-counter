package com.android.kissi.audio

import android.content.Context
import com.android.kissi.core.LogisticKissClassifier
import com.android.kissi.core.PersonalTrainingResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

data class PersonalModelRecord(
    val classifier: LogisticKissClassifier,
    val heldOutKissCaught: Int,
    val heldOutKissTotal: Int,
    val heldOutFalseCounts: Int,
    val heldOutNegativeTotal: Int,
    val threshold: Float,
    val trainedAtMs: Long
)

/**
 * Fully offline, local storage for the Phase 5 personalized kiss detection model.
 * Saved in private internal storage (`filesDir/personal_model.json`), excluded from backups.
 */
class PersonalModelStore private constructor(context: Context) {

    private val modelFile = File(context.applicationContext.filesDir, "personal_model.json")
    private val lock = Any()

    private val _record = MutableStateFlow<PersonalModelRecord?>(loadLocked())
    val record: StateFlow<PersonalModelRecord?> = _record.asStateFlow()

    fun save(result: PersonalTrainingResult, trainedAtMs: Long = System.currentTimeMillis()): PersonalModelRecord {
        synchronized(lock) {
            val saved = PersonalModelRecord(
                classifier = result.classifier,
                heldOutKissCaught = result.heldOutKissCaught,
                heldOutKissTotal = result.heldOutKissTotal,
                heldOutFalseCounts = result.heldOutFalseCounts,
                heldOutNegativeTotal = result.heldOutNegativeTotal,
                threshold = result.threshold,
                trainedAtMs = trainedAtMs
            )
            val json = JSONObject()
                .put("modelName", saved.classifier.modelName)
                .put("weights", floatArrayToJson(saved.classifier.weights))
                .put("bias", saved.classifier.bias.toDouble())
                .put("mean", floatArrayToJson(saved.classifier.mean))
                .put("std", floatArrayToJson(saved.classifier.std))
                .put("heldOutKissCaught", saved.heldOutKissCaught)
                .put("heldOutKissTotal", saved.heldOutKissTotal)
                .put("heldOutFalseCounts", saved.heldOutFalseCounts)
                .put("heldOutNegativeTotal", saved.heldOutNegativeTotal)
                .put("threshold", saved.threshold.toDouble())
                .put("perSampleNormalize", saved.classifier.perSampleNormalize)
                .put("trainedAtMs", saved.trainedAtMs)

            val tmp = File(modelFile.parentFile, "personal_model.json.tmp")
            FileOutputStream(tmp).use { out ->
                out.write(json.toString().toByteArray(Charsets.UTF_8))
                out.fd.sync()
            }
            if (modelFile.exists()) modelFile.delete()
            if (!tmp.renameTo(modelFile)) {
                modelFile.writeText(json.toString(), Charsets.UTF_8)
                tmp.delete()
            }
            _record.value = saved
            return saved
        }
    }

    fun delete() {
        synchronized(lock) {
            if (modelFile.exists()) modelFile.delete()
            _record.value = null
        }
    }

    fun currentRecord(): PersonalModelRecord? = _record.value

    private fun loadLocked(): PersonalModelRecord? {
        if (!modelFile.exists()) return null
        return try {
            val obj = JSONObject(modelFile.readText(Charsets.UTF_8))
            val weights = jsonToFloatArray(obj.getJSONArray("weights"))
            val mean = jsonToFloatArray(obj.getJSONArray("mean"))
            val std = jsonToFloatArray(obj.getJSONArray("std"))
            val clf = LogisticKissClassifier(
                weights = weights,
                bias = obj.getDouble("bias").toFloat(),
                mean = mean,
                std = std,
                modelName = obj.optString("modelName", "personalized-v1"),
                perSampleNormalize = obj.optBoolean("perSampleNormalize", true)
            )
            PersonalModelRecord(
                classifier = clf,
                heldOutKissCaught = obj.optInt("heldOutKissCaught", 0),
                heldOutKissTotal = obj.optInt("heldOutKissTotal", 10),
                heldOutFalseCounts = obj.optInt("heldOutFalseCounts", 0),
                heldOutNegativeTotal = obj.optInt("heldOutNegativeTotal", 0),
                threshold = obj.optDouble("threshold", 0.55).toFloat(),
                trainedAtMs = obj.optLong("trainedAtMs", 0L)
            )
        } catch (_: Throwable) {
            null
        }
    }

    private fun floatArrayToJson(arr: FloatArray): JSONArray = JSONArray().apply {
        for (v in arr) put(v.toDouble())
    }

    private fun jsonToFloatArray(arr: JSONArray): FloatArray = FloatArray(arr.length()) { i ->
        arr.optDouble(i, 0.0).toFloat()
    }

    companion object {
        @Volatile
        private var instance: PersonalModelStore? = null

        fun get(context: Context): PersonalModelStore =
            instance ?: synchronized(this) {
                instance ?: PersonalModelStore(context).also { instance = it }
            }
    }
}
