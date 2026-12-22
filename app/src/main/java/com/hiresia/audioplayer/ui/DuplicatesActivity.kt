package com.hiresia.audioplayer.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.hiresia.audioplayer.R
import com.hiresia.audioplayer.database.HiresiaLibraryDatabase
import com.hiresia.audioplayer.engine.AudioPlayerController
import com.hiresia.audioplayer.engine.QueueManager
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.DuplicateFinder
import com.hiresia.audioplayer.repository.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Diapasón: canciones repetidas. Las que no se quedan solo se ocultan; ningún archivo se borra. */
class DuplicatesActivity : AppCompatActivity() {

    private class Group(val tracks: List<AudioTrack>, var keep: Int = 0)

    private var groups = mutableListOf<Group>()
    private var hidden: List<AudioTrack> = emptyList()
    private val scheme by lazy { AudioSettingsRepository.getCurrentScheme() }
    private val adapter = GroupAdapter()
    private lateinit var tvStatus: TextView
    private lateinit var btnAll: MaterialButton
    private lateinit var btnHidden: MaterialButton
    private var busy = false

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun label(size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
    }

    private fun button(text: String, main: Boolean, onClick: () -> Unit) = MaterialButton(this).apply {
        this.text = text
        isAllCaps = false
        backgroundTintList = ColorStateList.valueOf(if (main) scheme.accent else scheme.surface2)
        setTextColor(if (main) scheme.onAccent else scheme.text)
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = scheme.page
        window.navigationBarColor = scheme.page

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(scheme.page)
            fitsSystemWindows = true
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(8), dp(16), 0) }
        top.addView(ImageButton(this).apply {
            setImageResource(R.drawable.ic_chevron_right)
            rotation = 180f
            setColorFilter(scheme.text)
            background = null
            contentDescription = "Volver"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        top.addView(label(20f, scheme.text, true).apply { text = "Canciones repetidas" })
        root.addView(top)

        tvStatus = label(13f, scheme.muted).apply { setPadding(dp(20), dp(4), dp(20), dp(8)); text = "Buscando…" }
        root.addView(tvStatus)

        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), dp(4)) }
        btnAll = button("", true) { confirmAll() }.apply { visibility = View.GONE }
        btnHidden = button("", false) { showHidden() }.apply { visibility = View.GONE }
        actions.addView(btnAll, LinearLayout.LayoutParams(-1, -2))
        actions.addView(btnHidden, LinearLayout.LayoutParams(-1, -2))
        root.addView(actions)

        root.addView(RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@DuplicatesActivity)
            adapter = this@DuplicatesActivity.adapter
            clipToPadding = false
            setPadding(dp(16), 0, dp(16), dp(24))
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            val found = withContext(Dispatchers.IO) { DuplicateFinder.find(MediaRepository.loadLocalTracks(this@DuplicatesActivity)) }
            hidden = withContext(Dispatchers.IO) { HiresiaLibraryDatabase.getInstance(this@DuplicatesActivity).getHiddenTracks() }
            groups = found.map { Group(it) }.toMutableList()
            adapter.notifyDataSetChanged()
            refreshHeader()
        }
    }

    private fun refreshHeader() {
        val extra = groups.sumOf { it.tracks.size - 1 }
        tvStatus.text = if (groups.isEmpty()) "No hay canciones repetidas en tu biblioteca."
            else "${groups.size} canciones están más de una vez. Elige cuál se queda; las demás se ocultan solo en Diapasón y tus archivos no se borran."
        btnAll.visibility = if (groups.isEmpty()) View.GONE else View.VISIBLE
        btnAll.text = "Ocultar todas las que sobran ($extra)"
        btnHidden.visibility = if (hidden.isEmpty()) View.GONE else View.VISIBLE
        btnHidden.text = "Ver ocultas (${hidden.size})"
    }

    private fun confirmAll() {
        val extra = groups.sumOf { it.tracks.size - 1 }
        MaterialAlertDialogBuilder(this)
            .setTitle("¿Ocultar $extra canciones?")
            .setMessage("De cada grupo se queda la que está marcada. Si la otra es parte de un álbum, el álbum se verá sin esa canción.\n\nNo se borra ningún archivo y puedes volver a mostrarlas desde \"Ver ocultas\".")
            .setPositiveButton("Ocultar") { _, _ -> hide(groups.toList()) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun hide(list: List<Group>) {
        if (busy) return
        busy = true
        lifecycleScope.launch {
            val n = withContext(Dispatchers.IO) {
                val db = HiresiaLibraryDatabase.getInstance(this@DuplicatesActivity)
                list.sumOf { g ->
                    val keep = g.tracks[g.keep]
                    val rest = g.tracks.filterIndexed { i, _ -> i != g.keep }
                    db.hideDuplicates(keep.id, rest.map { it.id })
                    rest.size
                }
            }
            MediaRepository.libraryDirty = true
            busy = false
            Toast.makeText(this@DuplicatesActivity, if (n == 1) "1 canción oculta" else "$n canciones ocultas", Toast.LENGTH_SHORT).show()
            reload()
        }
    }

    /* ---------- Borrar el archivo: siempre con la confirmación de Android ---------- */

    private class PendingDelete(val keep: AudioTrack, val rest: List<AudioTrack>)
    private var pendingDelete: PendingDelete? = null

    private val deleteLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()
    ) { finishDelete() }

    private fun askDelete(g: Group) {
        val keep = g.tracks[g.keep]
        fun canon(t: AudioTrack) = try { File(t.path).canonicalPath } catch (_: Exception) { t.path }
        val rest = g.tracks.filterIndexed { i, t -> i != g.keep && canon(t) != canon(keep) }
        val playing = AudioPlayerController.playbackState.value.currentTrack
        val problem = when {
            rest.isEmpty() -> "Es el mismo archivo; no hay nada que borrar"
            !File(keep.path).exists() -> "No encuentro el archivo que se quedaría, así que no borro el otro"
            playing != null && rest.any { it.path == playing.path } -> "Esa canción está sonando; pon otra y vuelve a intentar"
            else -> null
        }
        if (problem != null) { Toast.makeText(this, problem, Toast.LENGTH_LONG).show(); return }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (rest.size == 1) "¿Borrar este archivo?" else "¿Borrar estos ${rest.size} archivos?")
            .setMessage("Se borra del teléfono:\n" + rest.joinToString("\n") { "• " + fullPath(it) } +
                "\n\nSe queda:\n• " + fullPath(keep) +
                "\n\nNo se puede deshacer. Si solo no quieres verla dos veces, basta con ocultarla.")
            .setPositiveButton("Borrar") { _, _ -> startDelete(PendingDelete(keep, rest)) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun mediaUri(t: AudioTrack): android.net.Uri? {
        val base = android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        @Suppress("DEPRECATION")
        val data = android.provider.MediaStore.Audio.Media.DATA
        return contentResolver.query(base, arrayOf(android.provider.MediaStore.Audio.Media._ID), "$data = ?", arrayOf(t.path), null)
            ?.use { if (it.moveToFirst()) android.content.ContentUris.withAppendedId(base, it.getLong(0)) else null }
    }

    private fun startDelete(p: PendingDelete) {
        lifecycleScope.launch {
            val uris = withContext(Dispatchers.IO) { p.rest.map { mediaUri(it) } }
            if (uris.any { it == null }) {
                Toast.makeText(this@DuplicatesActivity, "Android no reconoce ese archivo como música; bórralo con tu explorador de archivos", Toast.LENGTH_LONG).show()
                return@launch
            }
            pendingDelete = p
            try {
                if (android.os.Build.VERSION.SDK_INT >= 30) {
                    val req = android.provider.MediaStore.createDeleteRequest(contentResolver, uris.filterNotNull())
                    deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(req.intentSender).build())
                } else {
                    withContext(Dispatchers.IO) { uris.filterNotNull().forEach { try { contentResolver.delete(it, null, null) } catch (_: SecurityException) {} } }
                    finishDelete()
                }
            } catch (e: Exception) {
                android.util.Log.w("Repetidas", "Borrar", e)
                Toast.makeText(this@DuplicatesActivity, "Android no permitió borrar ese archivo", Toast.LENGTH_LONG).show()
            }
        }
    }

    /** Solo se da por borrado lo que de verdad ya no existe. */
    private fun finishDelete() {
        val p = pendingDelete ?: return reload()
        pendingDelete = null
        lifecycleScope.launch {
            val gone = withContext(Dispatchers.IO) {
                val list = p.rest.filter { !File(it.path).exists() }
                if (list.isNotEmpty()) {
                    val db = HiresiaLibraryDatabase.getInstance(this@DuplicatesActivity)
                    db.hideDuplicates(p.keep.id, list.map { it.id }) // pasa favorita y listas a la que se queda
                    db.deleteSongs(list.map { it.id })
                }
                list
            }
            if (gone.isNotEmpty()) {
                QueueManager.removeTracksById(gone.map { it.id }.toSet())
                MediaRepository.libraryDirty = true
            }
            val msg = when (gone.size) { 0 -> "No se borró nada"; 1 -> "Archivo borrado"; else -> "${gone.size} archivos borrados" }
            Toast.makeText(this@DuplicatesActivity, msg, Toast.LENGTH_SHORT).show()
            reload()
        }
    }

    private fun showHidden() {
        val list = hidden
        val names = list.map { "${it.title} — ${it.artist}\n${it.technicalFormatString} \n${fullPath(it)}" }.toTypedArray()
        val checked = BooleanArray(list.size)
        fun unhide(ids: List<Long>) {
            if (ids.isEmpty()) return
            lifecycleScope.launch {
                withContext(Dispatchers.IO) { HiresiaLibraryDatabase.getInstance(this@DuplicatesActivity).unhideTracks(ids) }
                MediaRepository.libraryDirty = true
                Toast.makeText(this@DuplicatesActivity, if (ids.size == 1) "1 canción visible de nuevo" else "${ids.size} canciones visibles de nuevo", Toast.LENGTH_SHORT).show()
                reload()
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Canciones ocultas")
            .setMultiChoiceItems(names, checked) { _, i, v -> checked[i] = v }
            .setPositiveButton("Mostrar marcadas") { _, _ -> unhide(list.filterIndexed { i, _ -> checked[i] }.map { it.id }) }
            .setNeutralButton("Mostrar todas") { _, _ -> unhide(list.map { it.id }) }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    /** Ruta completa; "/storage/emulated/0" se muestra como "Interno" para que quepa mejor. */
    private fun fullPath(t: AudioTrack) =
        t.rawPath.ifEmpty { t.path }.replaceFirst("/storage/emulated/0/", "Interno/").replaceFirst("/storage/", "")

    private fun size(b: Long) = if (b > 0) " · %.1f MB".format(b / 1048576.0) else ""

    private inner class GroupAdapter : RecyclerView.Adapter<GroupAdapter.VH>() {
        inner class VH(val box: LinearLayout) : RecyclerView.ViewHolder(box)

        override fun getItemCount() = groups.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(LinearLayout(this@DuplicatesActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(scheme.surface) }
            setPadding(dp(16), dp(14), dp(16), dp(10))
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        })

        override fun onBindViewHolder(h: VH, position: Int) {
            val g = groups[position]
            h.box.removeAllViews()
            h.box.addView(label(16f, scheme.text, true).apply { text = g.tracks[0].title })
            h.box.addView(label(13f, scheme.muted).apply { text = g.tracks[0].artist })
            val best = g.tracks[0]
            val tie = DuplicateFinder.sameQuality(best, g.tracks[1])
            g.tracks.forEachIndexed { i, t ->
                val row = LinearLayout(this@DuplicatesActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(8), 0, 0)
                    setOnClickListener { g.keep = i; notifyItemChanged(groups.indexOf(g)) }
                }
                row.addView(RadioButton(this@DuplicatesActivity).apply {
                    isChecked = g.keep == i
                    isClickable = false
                    buttonTintList = ColorStateList.valueOf(if (g.keep == i) scheme.accent else scheme.muted)
                })
                val col = LinearLayout(this@DuplicatesActivity).apply { orientation = LinearLayout.VERTICAL }
                col.addView(label(14f, scheme.text).apply {
                    text = t.technicalFormatString + size(t.sizeBytes) + (if (i == 0 && !tie) "  · mejor calidad" else "") + (if (t.isLiked) "  ♥" else "")
                })
                col.addView(label(12f, scheme.muted).apply { text = "Álbum: ${t.album}\n${fullPath(t)}" })
                row.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
                h.box.addView(row)
            }
            h.box.addView(button("Dejar la marcada y ocultar las demás", false) { hide(listOf(g)) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            h.box.addView(button("Borrar las demás del teléfono…", false) { askDelete(g) }.apply {
                backgroundTintList = ColorStateList.valueOf(android.graphics.Color.TRANSPARENT)
                setTextColor(android.graphics.Color.parseColor("#FF8A80"))
            }, LinearLayout.LayoutParams(-1, -2))
        }
    }
}
