package com.hiresia.audioplayer.repository

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.hiresia.audioplayer.model.AudioTrack
import org.json.JSONArray
import java.util.concurrent.Executors

/**
 * Diapasón: historial de lo que se escucha, con fecha y tiempo real de escucha. Vive solo en el
 * teléfono, en su propia base de datos (historial.db) para no tocar la de la biblioteca.
 */
object PlayHistory {
    private const val TAG = "PlayHistory"
    private const val MIN_MS = 5_000L // menos que esto fue pasar de largo

    private class Db(ctx: Context) : SQLiteOpenHelper(ctx, "historial.db", null, 1) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE Escucha (_id INTEGER PRIMARY KEY AUTOINCREMENT, inicio INTEGER NOT NULL, ruta TEXT NOT NULL, titulo TEXT, artista TEXT, album TEXT, ms INTEGER NOT NULL, contada INTEGER NOT NULL, UNIQUE(inicio, ruta))")
        }
        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}
    }

    private class Session(val track: AudioTrack, val countable: Boolean) {
        var start = 0L; var heard = 0L; var saved = 0L; var lastPos = -1L; var total = 0L
        var rowId = -1L // solo lo toca el hilo de escritura
    }

    private var db: Db? = null
    private var session: Session? = null
    private val writer = Executors.newSingleThreadExecutor()

    fun key(t: AudioTrack) = t.rawPath.ifEmpty { t.path }

    @Synchronized
    private fun db(ctx: Context) = db ?: Db(ctx.applicationContext).also { db = it }

    /** Empieza una reproducción nueva. countable=false: es la misma de antes, retomada al abrir la app. */
    @Synchronized
    fun begin(ctx: Context, t: AudioTrack, countable: Boolean = true) {
        flush(ctx)
        session = Session(t, countable)
    }

    /** Se llama varias veces por segundo mientras suena. Los saltos de la barra no suman tiempo. */
    @Synchronized
    fun tick(ctx: Context, t: AudioTrack?, pos: Long, total: Long) {
        if (t == null) return
        var s = session
        if (s == null || key(s.track) != key(t)) { begin(ctx, t); s = session!! }
        val d = pos - s.lastPos
        if (s.lastPos >= 0 && d in 1..1500) {
            if (s.start == 0L) s.start = System.currentTimeMillis()
            s.heard += d
        }
        s.lastPos = pos
        s.total = total
        if (s.heard - s.saved >= 15_000) flush(ctx)
    }

    @Synchronized
    fun flush(ctx: Context) {
        val s = session ?: return
        if (s.heard < MIN_MS || s.heard == s.saved) return
        s.saved = s.heard
        val counted = s.countable && s.heard >= (if (s.total > 0) minOf(30_000L, s.total / 2) else 30_000L)
        val v = ContentValues().apply {
            put("inicio", s.start); put("ruta", key(s.track)); put("titulo", s.track.title); put("artista", s.track.artist)
            put("album", s.track.album); put("ms", s.heard); put("contada", if (counted) 1 else 0)
        }
        val h = db(ctx)
        writer.execute {
            try {
                if (s.rowId < 0) s.rowId = h.writableDatabase.insert("Escucha", null, v)
                else h.writableDatabase.update("Escucha", v, "_id = ?", arrayOf(s.rowId.toString()))
            } catch (e: Exception) { Log.w(TAG, "No se pudo guardar", e) }
        }
    }

    /** Espera a que se escriba lo pendiente. No llamar en el hilo principal. */
    private fun settle(ctx: Context) { flush(ctx); try { writer.submit {}.get() } catch (_: Exception) {} }

    fun load(ctx: Context, range: LongRange? = null): List<ListeningStats.Play> {
        settle(ctx)
        val out = mutableListOf<ListeningStats.Play>()
        val where = if (range == null) "" else " WHERE inicio BETWEEN ${range.first} AND ${range.last}"
        db(ctx).readableDatabase.rawQuery("SELECT inicio, ruta, titulo, artista, album, ms, contada FROM Escucha$where ORDER BY inicio", null).use { c ->
            while (c.moveToNext()) out += ListeningStats.Play(c.getLong(0), c.getString(1), c.getString(2) ?: "", c.getString(3) ?: "", c.getString(4) ?: "", c.getLong(5), c.getInt(6) == 1)
        }
        return out
    }

    fun totalMs(ctx: Context, range: LongRange): Long {
        settle(ctx)
        return db(ctx).readableDatabase.rawQuery("SELECT COALESCE(SUM(ms),0) FROM Escucha WHERE inicio BETWEEN ${range.first} AND ${range.last}", null)
            .use { if (it.moveToFirst()) it.getLong(0) else 0L }
    }

    /** Fecha del primer registro, o null si no hay nada. */
    fun first(ctx: Context): Long? {
        settle(ctx)
        return db(ctx).readableDatabase.rawQuery("SELECT MIN(inicio) FROM Escucha", null).use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
    }

    fun clear(ctx: Context) {
        synchronized(this) { session = null }
        val h = db(ctx)
        try { writer.submit { h.writableDatabase.delete("Escucha", null, null) }.get() } catch (e: Exception) { Log.w(TAG, "Borrar", e) }
    }

    /* ---------------- Respaldo ---------------- */

    fun toJson(ctx: Context): JSONArray {
        val a = JSONArray()
        load(ctx).forEach { a.put(JSONArray().put(it.start).put(it.path).put(it.title).put(it.artist).put(it.album).put(it.ms).put(if (it.counted) 1 else 0)) }
        return a
    }

    /** Suma lo del respaldo; lo que ya está no se repite. */
    fun merge(ctx: Context, a: JSONArray) {
        val w = db(ctx).writableDatabase
        w.beginTransaction()
        try {
            for (i in 0 until a.length()) {
                val r = a.optJSONArray(i) ?: continue
                if (r.optLong(0) <= 0 || r.optString(1).isBlank()) continue
                w.insertWithOnConflict("Escucha", null, ContentValues().apply {
                    put("inicio", r.optLong(0)); put("ruta", r.optString(1)); put("titulo", r.optString(2)); put("artista", r.optString(3))
                    put("album", r.optString(4)); put("ms", r.optLong(5)); put("contada", r.optInt(6))
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            w.setTransactionSuccessful()
        } finally { w.endTransaction() }
    }
}
