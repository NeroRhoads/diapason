package com.hiresia.audioplayer

import android.app.Activity
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Diapasón: si la app se cierra por un error, lo anota en el teléfono y lo muestra al volver a abrir.
 * No se envía a ningún lado: el usuario decide si lo copia o lo comparte.
 */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "ultimo_error.txt")

    private fun header(ms: Long) = "Diapasón ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}\n" +
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms)) + "\n\n"

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { file(app).writeText(header(System.currentTimeMillis()) + "Hilo: ${t.name}\n" + e.stackTraceToString().take(12_000)) } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
    }

    /** Cierres que Java no alcanza a ver: fallas del motor nativo o la app congelada (Android 11 o posterior). */
    private fun systemExit(ctx: Context): String? {
        if (Build.VERSION.SDK_INT < 30) return null
        val prefs = ctx.getSharedPreferences("diapason_errores", Context.MODE_PRIVATE)
        val seen = prefs.getLong("visto", 0L)
        val last = try { ctx.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(ctx.packageName, 0, 5) } catch (_: Exception) { return null }
        prefs.edit().putLong("visto", System.currentTimeMillis()).apply()
        if (seen == 0L) return null
        val x = last.firstOrNull {
            it.timestamp > seen && (it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || it.reason == ApplicationExitInfo.REASON_ANR)
        } ?: return null
        return header(x.timestamp) + (if (x.reason == ApplicationExitInfo.REASON_ANR) "La app dejó de responder: " else "Falla del motor nativo: ") + (x.description ?: "sin detalle")
    }

    fun showIfAny(a: Activity) {
        val f = file(a)
        val native = systemExit(a)
        val text = try { if (f.exists()) f.readText() else native } catch (_: Exception) { null } ?: return
        f.delete()
        MaterialAlertDialogBuilder(a)
            .setTitle("Diapasón se cerró por un error")
            .setMessage("Se guardó el detalle técnico. No se envía a ningún lado; puedes copiarlo o compartirlo para que se corrija.\n\n" + text.take(700))
            .setPositiveButton("Compartir") { _, _ ->
                a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Compartir error"))
            }
            .setNeutralButton("Copiar") { _, _ ->
                a.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Error de Diapasón", text))
                Toast.makeText(a, "Error copiado", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }
}
