package com.pereiranord.book.core.recorder

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.pereiranord.book.core.vault.ItemKind
import com.pereiranord.book.core.vault.Vault
import com.pereiranord.book.core.vault.VaultItem
import com.pereiranord.book.core.vault.VaultRegistry
import com.pereiranord.book.core.vault.VaultWriter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

enum class RecStatus { IDLE, RECORDING, PAUSED, SAVING }

data class RecState(
    val status: RecStatus = RecStatus.IDLE,
    val elapsedMs: Long = 0,
    val level: Float = 0f,
    val quality: RecQuality = RecQuality.NORMAL,
    val lastSaved: VaultItem? = null,
    val error: String? = null,
)

/**
 * Gravador: microfone → AAC (MediaCodec) → quadros ADTS → criptografia em tempo real.
 * Nenhum áudio em claro é gravado no disco. Continua com a tela apagada (serviço em primeiro
 * plano com notificação neutra) e mantém o cofre aberto só para si até terminar.
 */
object AudioRecorderEngine {
    private val _state = MutableStateFlow(RecState())
    val state: StateFlow<RecState> = _state.asStateFlow()

    @Volatile private var paused = false
    @Volatile private var stopRequested = false
    private var thread: Thread? = null

    val isActive: Boolean get() = _state.value.status == RecStatus.RECORDING || _state.value.status == RecStatus.PAUSED || _state.value.status == RecStatus.SAVING

    fun clearLast() = _state.update { it.copy(lastSaved = null, error = null) }

    @Synchronized
    fun start(context: Context, vault: Vault, quality: RecQuality, albumId: String?): Boolean {
        if (isActive) return false
        if (!VaultRegistry.retain(vault)) return false
        paused = false
        stopRequested = false
        _state.value = RecState(RecStatus.RECORDING, quality = quality)
        val app = context.applicationContext
        ContextCompat.startForegroundService(app, Intent(app, RecorderService::class.java).setAction(RecorderService.ACTION_START))
        thread = Thread({ run(vault, quality, albumId) }, "book-recorder").apply { start() }
        return true
    }

    fun pause() { if (_state.value.status == RecStatus.RECORDING) { paused = true; _state.update { it.copy(status = RecStatus.PAUSED, level = 0f) } } }
    fun resume() { if (_state.value.status == RecStatus.PAUSED) { paused = false; _state.update { it.copy(status = RecStatus.RECORDING) } } }
    fun stop() { if (_state.value.status == RecStatus.RECORDING || _state.value.status == RecStatus.PAUSED) { stopRequested = true; paused = false } }

    @SuppressLint("MissingPermission")
    private fun openRecord(q: RecQuality): Pair<AudioRecord, Int>? {
        for (channels in listOf(q.channels, 1).distinct()) {
            val mask = if (channels == 2) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(q.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT)
            if (min <= 0) continue
            val r = runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, q.sampleRate, mask, AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 2, 16384)) }.getOrNull()
            if (r != null && r.state == AudioRecord.STATE_INITIALIZED) return r to channels
            r?.release()
        }
        return null
    }

    private fun run(vault: Vault, q: RecQuality, albumId: String?) {
        val startedAt = System.currentTimeMillis()
        val itemId = VaultWriter.newId()
        var record: AudioRecord? = null
        var codec: MediaCodec? = null
        var out: OutputStream? = null
        var totalFrames = 0L
        var bytes = 0L
        var channels = q.channels
        try {
            val (r, ch) = openRecord(q) ?: error("Microfone indisponível")
            record = r; channels = ch
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, q.sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, if (channels == 1) minOf(q.bitRate, 128_000) else q.bitRate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }
            val sink = vault.openBlobWriter(itemId)
            out = sink
            r.startRecording()
            val pcm = ByteArray(4096 * channels)
            val info = MediaCodec.BufferInfo()
            var lastUi = 0L

            fun drain(untilEos: Boolean): Boolean {
                while (true) {
                    val idx = codec.dequeueOutputBuffer(info, if (untilEos) 10_000 else 0)
                    if (idx == MediaCodec.INFO_TRY_AGAIN_LATER) { if (untilEos) continue else return false }
                    if (idx < 0) continue
                    val ob = codec.getOutputBuffer(idx)
                    if (ob != null && info.size > 0 && (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        val frame = ByteArray(info.size).also { ob.get(it) }
                        sink.write(Adts.header(frame.size, q.sampleRate, channels))
                        sink.write(frame)
                        bytes += 7 + frame.size
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true
                }
            }

            while (!stopRequested) {
                if (paused) {
                    if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop()
                    drain(false)
                    Thread.sleep(60)
                    continue
                }
                if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) r.startRecording()
                val n = r.read(pcm, 0, pcm.size)
                if (n <= 0) continue
                // Nível do microfone (para o medidor na tela)
                var sum = 0.0
                var i = 0
                while (i + 1 < n) { val s = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8); sum += s.toShort() * s.toShort().toDouble(); i += 2 }
                val rms = sqrt(sum / (n / 2).coerceAtLeast(1)) / 32768.0
                var off = 0
                while (off < n) {
                    val inIdx = codec.dequeueInputBuffer(10_000)
                    if (inIdx < 0) { drain(false); continue }
                    val ib = codec.getInputBuffer(inIdx)!!
                    ib.clear()
                    val len = minOf(n - off, ib.capacity())
                    ib.put(pcm, off, len)
                    val pts = totalFrames * 1_000_000L / q.sampleRate
                    codec.queueInputBuffer(inIdx, 0, len, pts, 0)
                    totalFrames += len / (2 * channels)
                    off += len
                }
                drain(false)
                val now = System.currentTimeMillis()
                if (now - lastUi > 100) {
                    lastUi = now
                    val elapsed = totalFrames * 1000 / q.sampleRate
                    _state.update { it.copy(elapsedMs = elapsed, level = (rms * 4).toFloat().coerceIn(0f, 1f)) }
                }
            }
            _state.update { it.copy(status = RecStatus.SAVING, level = 0f) }
            if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop()
            val eosIdx = codec.dequeueInputBuffer(100_000)
            if (eosIdx >= 0) codec.queueInputBuffer(eosIdx, 0, 0, totalFrames * 1_000_000L / q.sampleRate, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
            sink.close(); out = null
            pcm.fill(0)
            if (totalFrames == 0L) {
                vault.discardBlob(itemId)
                _state.value = RecState(RecStatus.IDLE, quality = q)
                return
            }
            vault.commitBlob(itemId)
            val durationMs = totalFrames * 1000 / q.sampleRate
            val name = "Gravação " + SimpleDateFormat("yyyy-MM-dd HH'h'mm", Locale.US).format(Date(startedAt)) + ".aac"
            val item = VaultItem(itemId, name, "audio/aac", ItemKind.AUDIO, bytes, System.currentTimeMillis(), startedAt, durationMs = durationMs, albumId = albumId)
            runBlocking { vault.update { it.copy(items = it.items + item) } }
            _state.value = RecState(RecStatus.IDLE, elapsedMs = durationMs, quality = q, lastSaved = item)
        } catch (e: Exception) {
            runCatching { out?.close() }
            vault.discardBlob(itemId)
            vault.deleteItemFiles(itemId)
            _state.value = RecState(RecStatus.IDLE, quality = q, error = e.message ?: "Falha na gravação")
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            VaultRegistry.release(vault)
        }
    }
}
