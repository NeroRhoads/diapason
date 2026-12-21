package com.hiresia.audioplayer.engine

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.util.Log
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.ui.views.WaveformView
import java.io.File
import java.nio.ByteOrder
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Diapasón: calcula la forma de onda de una canción una sola vez (decodificando en segundo plano)
 * y la guarda en filesDir/ondas para no repetir el trabajo.
 */
object WaveformCache {
    private const val TAG = "WaveformCache"

    private fun file(ctx: Context, t: AudioTrack): File {
        val dir = File(ctx.filesDir, "ondas").apply { mkdirs() }
        val key = (t.rawPath.ifEmpty { t.path }).hashCode().toUInt().toString(16)
        return File(dir, "$key.bin")
    }

    fun cached(ctx: Context, t: AudioTrack): FloatArray? = try {
        val f = file(ctx, t)
        if (f.exists() && f.length() == WaveformView.BARS.toLong()) f.readBytes().map { (it.toInt() and 0xFF) / 255f }.toFloatArray() else null
    } catch (_: Exception) { null }

    /** Bloqueante: llamar desde un hilo de fondo. */
    fun compute(ctx: Context, t: AudioTrack): FloatArray? {
        cached(ctx, t)?.let { return it }
        if (t.isDsd || t.durationMs <= 0) return null
        val n = WaveformView.BARS
        val sum = DoubleArray(n); val cnt = LongArray(n)
        val ex = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            val local = listOf(t.rawPath, t.path).firstOrNull { it.startsWith("/") && File(it).canRead() }
            if (local != null) ex.setDataSource(local) else ex.setDataSource(ctx, Uri.parse(t.path), null)
            var idx = -1
            for (i in 0 until ex.trackCount) {
                if (ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { idx = i; break }
            }
            if (idx < 0) return null
            ex.selectTrack(idx)
            val fmt = ex.getTrackFormat(idx)
            val durUs = (t.durationMs * 1000L).coerceAtLeast(1L)
            codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!)
            codec.configure(fmt, null, null, 0)
            codec.start()
            val info = MediaCodec.BufferInfo()
            var inDone = false; var outDone = false
            var isFloat = false; var channels = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            while (!outDone) {
                if (!inDone) {
                    val ib = codec.dequeueInputBuffer(10_000)
                    if (ib >= 0) {
                        val buf = codec.getInputBuffer(ib)!!
                        val size = ex.readSampleData(buf, 0)
                        if (size < 0) {
                            codec.queueInputBuffer(ib, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true
                        } else {
                            codec.queueInputBuffer(ib, 0, size, ex.sampleTime, 0); ex.advance()
                        }
                    }
                }
                val ob = codec.dequeueOutputBuffer(info, 10_000)
                if (ob == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    val of = codec.outputFormat
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                    isFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
                        of.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                } else if (ob >= 0) {
                    val buf = codec.getOutputBuffer(ob)!!.order(ByteOrder.nativeOrder())
                    buf.position(info.offset); buf.limit(info.offset + info.size)
                    val b = ((info.presentationTimeUs.toDouble() / durUs) * n).toInt().coerceIn(0, n - 1)
                    // Se toma 1 de cada 4 cuadros: suficiente para la forma y mucho más rápido
                    if (isFloat) {
                        val fb = buf.asFloatBuffer(); var i = 0
                        while (i < fb.limit()) { val v = fb.get(i).toDouble(); sum[b] += v * v; cnt[b]++; i += channels * 4 }
                    } else {
                        val sb = buf.asShortBuffer(); var i = 0
                        while (i < sb.limit()) { val v = sb.get(i) / 32768.0; sum[b] += v * v; cnt[b]++; i += channels * 4 }
                    }
                    codec.releaseOutputBuffer(ob, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                }
            }
            val rms = FloatArray(n) { if (cnt[it] > 0) sqrt(sum[it] / cnt[it]).toFloat() else 0f }
            val mx = rms.maxOrNull()?.takeIf { it > 0f } ?: return null
            val out = FloatArray(n) { (rms[it] / mx).toDouble().pow(0.8).toFloat().coerceIn(0.06f, 1f) }
            try { file(ctx, t).writeBytes(ByteArray(n) { (out[it] * 255).toInt().toByte() }) } catch (_: Exception) {}
            return out
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo calcular la onda de ${t.title}: ${e.message}")
            return null
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            try { codec?.release() } catch (_: Exception) {}
            try { ex.release() } catch (_: Exception) {}
        }
    }
}
