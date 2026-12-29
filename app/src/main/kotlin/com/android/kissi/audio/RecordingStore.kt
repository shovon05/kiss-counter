package com.android.kissi.audio

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Thread-safe local repository for recorded WAV files, metadata, kiss timestamps,
 * crash recovery, and M4A export caching.
 */
class RecordingStore private constructor(context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()

    val recordingsDir: File = File(appContext.filesDir, "recordings").apply { mkdirs() }
    val exportsDir: File = File(appContext.cacheDir, "exports").apply { mkdirs() }
    private val indexFile = File(recordingsDir, "metadata.json")

    private val _recordings = MutableStateFlow<List<RecordingMetadata>>(emptyList())
    val recordings: StateFlow<List<RecordingMetadata>> = _recordings.asStateFlow()

    @Volatile
    var activeRecordingId: String? = null

    init {
        // Initial load stays lightweight; crash recovery runs asynchronously from MainActivity
        _recordings.value = synchronized(lock) {
            loadIndexLocked().sortedByDescending { it.createdAtMs }
        }
    }

    fun getAudioFile(metadata: RecordingMetadata): File = File(recordingsDir, metadata.fileName)

    fun getDenoisedFile(metadata: RecordingMetadata): File? =
        metadata.denoisedFileName?.takeIf { it.isNotBlank() }?.let { File(recordingsDir, it) }

    fun getTempFileForId(id: String): File = File(recordingsDir, "$id.wav.tmp")

    fun getFinalFileForId(id: String): File = File(recordingsDir, "$id.wav")

    /**
     * Generates a separate noise-reduced copy (`<id>_denoised.wav`) for [id] without
     * ever modifying the original unprocessed recording.
     */
    fun generateDenoisedCopy(id: String): RecordingMetadata? {
        val meta = _recordings.value.find { it.id == id } ?: return null
        val original = getAudioFile(meta)
        if (!original.exists()) return null
        val denoisedName = "${meta.id}_denoised.wav"
        val denoisedFile = File(recordingsDir, denoisedName)
        NoiseReducer.reduceNoiseToCopy(original, denoisedFile)
        val updated = meta.copy(denoisedFileName = denoisedName)
        upsert(updated)
        return updated
    }

    fun nextDefaultTitle(mode: RecordingMode, createdAtMs: Long = System.currentTimeMillis()): String {
        val stamp = SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(createdAtMs))
        return when (mode) {
            RecordingMode.VOICE_AND_KISS -> "Kiss note · $stamp"
            RecordingMode.VOICE_ONLY -> "Voice note · $stamp"
        }
    }

    /**
     * Recovers any half-written `.wav.tmp` recordings left behind by a crash or sudden stop,
     * repairs stale headers on existing `.wav` files, and refreshes [recordings].
     * Returns how many interrupted recordings were recovered.
     */
    fun recoverAndReload(): Int {
        synchronized(lock) {
            recordingsDir.mkdirs()
            val items = loadIndexLocked().toMutableList()
            val byFileName = items.associateBy { it.fileName }.toMutableMap()
            var recoveredCount = 0
            var dirty = false

            val activeTmpName = activeRecordingId?.let { "$it.wav.tmp" }
            val files = recordingsDir.listFiles().orEmpty()

            // 1. Recover orphaned *.wav.tmp files
            for (file in files) {
                if (!file.isFile || !file.name.endsWith(".wav.tmp")) continue
                if (file.name == activeTmpName) continue

                val id = file.name.removeSuffix(".wav.tmp")
                val targetWav = File(recordingsDir, "$id.wav")
                if (WavFileFormat.recoverPartialWav(file, targetWav)) {
                    recoveredCount++
                    val fmt = WavFileFormat.readFormat(targetWav)
                    val now = targetWav.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                    if (!byFileName.containsKey(targetWav.name)) {
                        val recoveredMeta = RecordingMetadata(
                            id = id,
                            title = "Recovered · ${SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(now))}",
                            fileName = targetWav.name,
                            createdAtMs = now,
                            durationMs = fmt?.durationMs ?: 0L,
                            sampleRateHz = fmt?.sampleRateHz ?: RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
                            channels = fmt?.channels ?: RecordingMetadata.DEFAULT_CHANNELS,
                            mode = RecordingMode.VOICE_ONLY,
                            kissMarkers = emptyList(),
                            audioSourceName = "RECOVERED",
                            sizeBytes = targetWav.length()
                        )
                        items.add(recoveredMeta)
                        byFileName[targetWav.name] = recoveredMeta
                        dirty = true
                    }
                }
            }

            // 2. Repair stale headers & drop metadata for deleted files
            val kept = mutableListOf<RecordingMetadata>()
            for (meta in items) {
                val wav = File(recordingsDir, meta.fileName)
                if (!wav.exists() || wav.length() <= WavFileFormat.HEADER_SIZE_BYTES) {
                    dirty = true
                    continue
                }
                if (WavFileFormat.needsHeaderRepair(wav)) {
                    WavFileFormat.patchHeader(wav, meta.sampleRateHz, meta.channels)
                    recoveredCount++
                    dirty = true
                }
                val fmt = WavFileFormat.readFormat(wav)
                val updated = meta.copy(
                    durationMs = fmt?.durationMs ?: meta.durationMs,
                    sizeBytes = wav.length()
                )
                if (updated != meta) dirty = true
                kept.add(updated)
            }

            // 3. Pick up any untracked *.wav files on disk
            val trackedNames = kept.map { it.fileName }.toSet()
            val trackedDenoised = kept.mapNotNull { it.denoisedFileName }.toSet()
            for (file in recordingsDir.listFiles().orEmpty()) {
                if (!file.isFile || !file.name.endsWith(".wav")) continue
                if (file.name in trackedNames || file.name in trackedDenoised || file.name.endsWith("_denoised.wav")) continue
                if (file.length() <= WavFileFormat.HEADER_SIZE_BYTES) continue
                if (WavFileFormat.needsHeaderRepair(file)) {
                    WavFileFormat.patchHeader(
                        file,
                        RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ,
                        RecordingMetadata.DEFAULT_CHANNELS
                    )
                }
                val fmt = WavFileFormat.readFormat(file) ?: continue
                val id = file.name.removeSuffix(".wav")
                val created = file.lastModified().takeIf { it > 0L } ?: System.currentTimeMillis()
                kept.add(
                    RecordingMetadata(
                        id = id,
                        title = "Recovered · ${SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(created))}",
                        fileName = file.name,
                        createdAtMs = created,
                        durationMs = fmt.durationMs,
                        sampleRateHz = fmt.sampleRateHz,
                        channels = fmt.channels,
                        mode = RecordingMode.VOICE_ONLY,
                        kissMarkers = emptyList(),
                        audioSourceName = "RECOVERED",
                        sizeBytes = file.length()
                    )
                )
                dirty = true
            }

            val sorted = kept.sortedByDescending { it.createdAtMs }
            if (dirty) saveIndexLocked(sorted)
            _recordings.value = sorted
            return recoveredCount
        }
    }

    fun upsert(metadata: RecordingMetadata) {
        synchronized(lock) {
            val next = _recordings.value
                .filterNot { it.id == metadata.id }
                .toMutableList()
                .apply { add(metadata) }
                .sortedByDescending { it.createdAtMs }
            saveIndexLocked(next)
            _recordings.value = next
        }
    }

    fun rename(id: String, newTitle: String) {
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return
        synchronized(lock) {
            val next = _recordings.value.map { meta ->
                if (meta.id == id) meta.copy(title = cleaned.take(64)) else meta
            }
            saveIndexLocked(next)
            _recordings.value = next
        }
    }

    fun delete(id: String) {
        synchronized(lock) {
            val target = _recordings.value.find { it.id == id }
            if (target != null) {
                File(recordingsDir, target.fileName).delete()
                target.denoisedFileName?.let { File(recordingsDir, it).delete() }
                File(exportsDir, "${sanitizeExportBaseName(target.title)}.m4a").delete()
                File(exportsDir, "${sanitizeExportBaseName(target.title)}_clean.m4a").delete()
            }
            val next = _recordings.value.filterNot { it.id == id }
            saveIndexLocked(next)
            _recordings.value = next
        }
    }

    private fun loadIndexLocked(): List<RecordingMetadata> {
        if (!indexFile.exists()) return emptyList()
        return try {
            val raw = indexFile.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val fileName = obj.optString("fileName")
                    if (id.isBlank() || fileName.isBlank()) continue
                    val modeName = obj.optString("mode", RecordingMode.VOICE_AND_KISS.name)
                    val mode = runCatching { RecordingMode.valueOf(modeName) }
                        .getOrDefault(RecordingMode.VOICE_AND_KISS)
                    val markersArr = obj.optJSONArray("kissMarkers") ?: JSONArray()
                    val markers = buildList {
                        for (j in 0 until markersArr.length()) {
                            val m = markersArr.optJSONObject(j) ?: continue
                            add(
                                KissMarker(
                                    timestampMs = m.optLong("t", 0L).coerceAtLeast(0L),
                                    confidence = m.optDouble("c", 0.0).toFloat().coerceIn(0f, 1f)
                                )
                            )
                        }
                    }
                    add(
                        RecordingMetadata(
                            id = id,
                            title = obj.optString("title", "Recording"),
                            fileName = fileName,
                            createdAtMs = obj.optLong("createdAtMs", 0L),
                            durationMs = obj.optLong("durationMs", 0L),
                            sampleRateHz = obj.optInt("sampleRateHz", RecordingMetadata.DEFAULT_SAMPLE_RATE_HZ),
                            channels = obj.optInt("channels", RecordingMetadata.DEFAULT_CHANNELS),
                            mode = mode,
                            kissMarkers = markers,
                            audioSourceName = obj.optString("audioSourceName", "MIC"),
                            sizeBytes = obj.optLong("sizeBytes", 0L),
                            denoisedFileName = obj.optString("denoisedFileName", "").takeIf { it.isNotBlank() }
                        )
                    )
                }
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun saveIndexLocked(items: List<RecordingMetadata>) {
        val arr = JSONArray()
        for (item in items) {
            val markersArr = JSONArray()
            for (m in item.kissMarkers) {
                markersArr.put(
                    JSONObject()
                        .put("t", m.timestampMs)
                        .put("c", m.confidence.toDouble())
                )
            }
            arr.put(
                JSONObject()
                    .put("id", item.id)
                    .put("title", item.title)
                    .put("fileName", item.fileName)
                    .put("createdAtMs", item.createdAtMs)
                    .put("durationMs", item.durationMs)
                    .put("sampleRateHz", item.sampleRateHz)
                    .put("channels", item.channels)
                    .put("mode", item.mode.name)
                    .put("kissMarkers", markersArr)
                    .put("audioSourceName", item.audioSourceName)
                    .put("sizeBytes", item.sizeBytes)
                    .put("denoisedFileName", item.denoisedFileName ?: "")
            )
        }
        val tmp = File(recordingsDir, "metadata.json.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(arr.toString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (!tmp.renameTo(indexFile)) {
            indexFile.writeText(arr.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        @Volatile
        private var instance: RecordingStore? = null

        fun get(context: Context): RecordingStore =
            instance ?: synchronized(this) {
                instance ?: RecordingStore(context).also { instance = it }
            }
    }
}
