package com.hiresia.audioplayer.service

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import androidx.core.graphics.ColorUtils
import com.hiresia.audioplayer.R
import com.hiresia.audioplayer.engine.AudioPlayerController
import com.hiresia.audioplayer.engine.PlaybackSession
import com.hiresia.audioplayer.engine.TrackCover
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Diapasón: widget de una fila; si se hace más alto, cambia a la versión con portada grande. */
class MediaWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = refreshAsync(context)

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle?) = refreshAsync(context)

    private fun refreshAsync(context: Context) {
        val pending = goAsync()
        val app = context.applicationContext
        scope.launch { try { updateAllWidgets(app) } finally { pending.finish() } }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action
        if (action !in ACTIONS) { super.onReceive(context, intent); return }
        val pending = goAsync()
        val app = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch {
            try {
                withTimeoutOrNull(8000) {
                    val c = AudioPlayerController
                    if (c.playbackState.value.currentTrack == null && !c.restoreSession()) {
                        openApp(app); return@withTimeoutOrNull
                    }
                    when (action) {
                        TOGGLE -> c.togglePlayPause()
                        NEXT -> c.next()
                        PREV -> c.previous()
                        LIKE -> c.toggleLikeCurrent()
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Acción del widget", e)
            } finally { pending.finish() }
        }
    }

    private fun openApp(ctx: Context) {
        try { ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    companion object {
        private const val TAG = "MediaWidget"
        const val EXTRA_OPEN_PLAYER = "abrir_reproductor"
        private const val TOGGLE = "app.diapason.musica.WIDGET_TOGGLE"
        private const val NEXT = "app.diapason.musica.WIDGET_NEXT"
        private const val PREV = "app.diapason.musica.WIDGET_PREV"
        private const val LIKE = "app.diapason.musica.WIDGET_LIKE"
        private val ACTIONS = setOf(TOGGLE, NEXT, PREV, LIKE)
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        private const val GRAY = 0xFFAAB0B8.toInt()
        private const val BLUE = 0xFF6DB3FF.toInt()

        private fun ids(ctx: Context, m: AppWidgetManager) =
            m.getAppWidgetIds(ComponentName(ctx, MediaWidgetProvider::class.java))

        fun refresh(ctx: Context) { val app = ctx.applicationContext; scope.launch { updateAllWidgets(app) } }

        /** Dibuja todos los widgets. Lee la portada, así que va en un hilo de fondo. */
        @Synchronized
        fun updateAllWidgets(context: Context) {
            try {
                val m = AppWidgetManager.getInstance(context) ?: return
                val ids = ids(context, m)
                if (ids.isEmpty()) return
                val st = AudioPlayerController.playbackState.value
                val saved = if (st.currentTrack == null) PlaybackSession.peek(context) else null
                val track = st.currentTrack ?: saved?.first
                val pos = if (st.currentTrack != null) st.currentPositionMs else saved?.second ?: 0L
                val cover = track?.let { TrackCover.load(context, it) }
                val accent = if (st.isPlaying) accentOf(cover) else GRAY
                for (id in ids) {
                    val o = m.getAppWidgetOptions(id)
                    val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0)
                    val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 320)
                    m.updateAppWidget(id, build(context, track, pos, st.isPlaying, cover, accent, h >= 130, w))
                }
            } catch (e: Exception) { Log.w(TAG, "No se pudo actualizar el widget", e) }
        }

        /** Solo mueve la barra de avance; se llama cada pocos segundos con la pantalla encendida. */
        fun updateProgress(context: Context) {
            try {
                val m = AppWidgetManager.getInstance(context) ?: return
                val ids = ids(context, m)
                if (ids.isEmpty()) return
                if ((context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == false) return
                val st = AudioPlayerController.playbackState.value
                if (st.totalDurationMs <= 0) return
                val v = RemoteViews(context.packageName, R.layout.widget_large)
                v.setProgressBar(R.id.widgetProgress, 1000, (st.currentPositionMs * 1000 / st.totalDurationMs).toInt().coerceIn(0, 1000), false)
                for (id in ids) {
                    if (m.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) >= 130) m.partiallyUpdateAppWidget(id, v)
                }
            } catch (_: Exception) {}
        }

        private fun build(ctx: Context, t: AudioTrack?, pos: Long, playing: Boolean, cover: Bitmap?, accent: Int, large: Boolean, widthDp: Int): RemoteViews {
            val v = RemoteViews(ctx.packageName, if (large) R.layout.widget_large else R.layout.widget_small)
            v.setTextViewText(R.id.widgetTitle, t?.title ?: "Diapasón")
            val hasAlbum = t != null && t.album.isNotBlank() && !t.album.equals("Unknown Album", true)
            v.setTextViewText(R.id.widgetArtist, when {
                t == null -> "Toca para elegir música"
                large && hasAlbum -> "${t.artist} · ${t.album}"
                else -> t.artist
            })
            if (cover != null) v.setImageViewBitmap(R.id.widgetCover, rounded(cover)) else v.setImageViewResource(R.id.widgetCover, R.mipmap.ic_launcher)
            v.setInt(R.id.widgetTint, "setColorFilter", accent)
            v.setInt(R.id.widgetPlayCircle, "setColorFilter", accent)
            v.setInt(R.id.widgetPrev, "setColorFilter", accent)
            v.setInt(R.id.widgetNext, "setColorFilter", accent)
            v.setImageViewResource(R.id.widgetPlayIcon, if (playing) R.drawable.ic_pause_black else R.drawable.ic_play_black)
            v.setInt(R.id.widgetPlayIcon, "setColorFilter", if (ColorUtils.calculateLuminance(accent) > 0.25) Color.parseColor("#0E141C") else Color.WHITE)
            v.setContentDescription(R.id.widgetPlay, if (playing) "Pausar" else "Reproducir")
            if (!large) v.setViewVisibility(R.id.widgetPrev, if (widthDp < 260) View.GONE else View.VISIBLE)

            if (large) {
                val total = t?.durationMs ?: 0L
                v.setProgressBar(R.id.widgetProgress, 1000, if (total > 0) (pos * 1000 / total).toInt().coerceIn(0, 1000) else 0, false)
                if (Build.VERSION.SDK_INT >= 31) v.setColorStateList(R.id.widgetProgress, "setProgressTintList", android.content.res.ColorStateList.valueOf(accent))
                // El sistema hace avanzar este contador solo, sin despertar a la app
                v.setChronometer(R.id.widgetPosition, SystemClock.elapsedRealtime() - pos, null, playing)
                v.setTextViewText(R.id.widgetDuration, "%02d:%02d".format(total / 60000, total / 1000 % 60))
                v.setImageViewResource(R.id.widgetLike, if (t?.isLiked == true) R.drawable.ic_card_heart else R.drawable.ic_heart_outline)
                v.setInt(R.id.widgetLike, "setColorFilter", accent)
                v.setOnClickPendingIntent(R.id.widgetLike, action(ctx, LIKE, 4))
            }
            v.setOnClickPendingIntent(R.id.widgetPlay, action(ctx, TOGGLE, 1))
            v.setOnClickPendingIntent(R.id.widgetNext, action(ctx, NEXT, 2))
            v.setOnClickPendingIntent(R.id.widgetPrev, action(ctx, PREV, 3))
            val open = PendingIntent.getActivity(ctx, 100,
                Intent(ctx, MainActivity::class.java).putExtra(EXTRA_OPEN_PLAYER, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            v.setOnClickPendingIntent(R.id.widgetRoot, open)
            return v
        }

        private fun action(ctx: Context, a: String, code: Int) = PendingIntent.getBroadcast(ctx, code,
            Intent(ctx, MediaWidgetProvider::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        private var accentFor: Bitmap? = null
        private var accentColor = BLUE

        /** Mismo criterio que la pantalla de reproducción; azul Acero si la portada no tiene color. */
        private fun accentOf(b: Bitmap?): Int {
            if (b == null) return BLUE
            if (b === accentFor) return accentColor
            val p = androidx.palette.graphics.Palette.from(b).maximumColorCount(16).generate()
            val hsl = (p.vibrantSwatch ?: p.lightVibrantSwatch ?: p.mutedSwatch ?: p.dominantSwatch)?.hsl?.copyOf()
            accentColor = if (hsl == null || hsl[1] < 0.18f) BLUE else {
                hsl[1] = hsl[1].coerceAtLeast(0.45f); hsl[2] = hsl[2].coerceIn(0.62f, 0.78f)
                ColorUtils.HSLToColor(hsl)
            }
            accentFor = b
            return accentColor
        }

        /** Portada cuadrada de 360 px con esquinas redondeadas (los widgets no pueden recortarlas solos). */
        private fun rounded(src: Bitmap): Bitmap {
            val size = 360
            val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val s = size / minOf(src.width, src.height).toFloat()
            val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
            shader.setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate((size - src.width * s) / 2f, (size - src.height * s) / 2f) })
            Canvas(out).drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), size * 0.13f, size * 0.13f,
                Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { this.shader = shader })
            return out
        }
    }
}
