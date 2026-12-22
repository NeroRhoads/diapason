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
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.DuplicateFinder
import com.hiresia.audioplayer.repository.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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
        }
    }
}
