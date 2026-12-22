package com.hiresia.audioplayer.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Log
import com.hiresia.audioplayer.model.AudioTrack
import java.io.File

/** Diapasón: portada de una canción (512 px aprox.) para la notificación y el widget. Guarda la última. */
object TrackCover {
    private var key: String? = null
    private var bitmap: Bitmap? = null

    @Synchronized
    fun load(ctx: Context, track: AudioTrack): Bitmap? {
        val k = track.path + "|" + (track.albumArtUri?.toString() ?: "")
        if (k == key) return bitmap
        val bmp = try {
            val uri = track.albumArtUri
            val bytes: ByteArray? = if (uri != null) ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } else {
                val mmr = MediaMetadataRetriever()
                try {
                    val p = listOf(track.rawPath, track.path).firstOrNull { it.startsWith("/") && File(it).canRead() }
                    if (p != null) { mmr.setDataSource(p); mmr.embeddedPicture } else null
                } finally { try { mmr.release() } catch (_: Exception) {} }
            }
            bytes?.let { b ->
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, o)
                var sample = 1
                while (o.outWidth / (sample * 2) >= 512 && o.outHeight / (sample * 2) >= 512) sample *= 2
                BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        } catch (e: Exception) {
            Log.w("TrackCover", "Sin portada: ${e.message}")
            null
        }
        key = k
        bitmap = bmp
        return bmp
    }
}
