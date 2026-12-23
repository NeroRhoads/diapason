package com.hiresia.audioplayer.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.hiresia.audioplayer.R
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.repository.AlbumCovers
import com.hiresia.audioplayer.repository.AlbumMatcher
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.MediaRepository
import com.hiresia.audioplayer.repository.MusicBrainz
import com.hiresia.audioplayer.repository.TagOverrides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Diapasón: corrige de una vez los datos de un álbum con MusicBrainz. Se guarda en la app; los archivos no se tocan. */
class AlbumFixActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_ALBUM = "album"
        const val EXTRA_IDS = "ids"
        const val EXTRA_MSG = "mensaje"
    }

    private class Row(val track: AudioTrack, val remote: AlbumMatcher.Remote?, val sure: Boolean) {
        var on = sure || remote == null // las que no están en la edición solo reciben el año
        val off = mutableSetOf<String>() // cambios que el usuario quitó en esta canción
    }
    private class Change(val label: String, val before: String, val after: String)

    private val scheme by lazy { AudioSettingsRepository.getCurrentScheme() }
    private var album = ""
    private var tracks: List<AudioTrack> = emptyList()
    private var releases: List<MusicBrainz.Release> = emptyList()
    private var current: MusicBrainz.Release? = null
    private var rows: List<Row> = emptyList()
    private var shown: List<Row> = emptyList()
    private var job: Job? = null
    private var queryAlbum = ""
    private var queryArtist = ""

    private val adapter = RowAdapter()
    private lateinit var tvStatus: TextView
    private lateinit var btnEdition: MaterialButton
    private lateinit var btnRetry: MaterialButton
    private lateinit var btnItunes: MaterialButton
    private lateinit var btnApply: MaterialButton
    private var baseStatus = ""
    private lateinit var btnRestore: MaterialButton
    private lateinit var fields: LinearLayout
    private lateinit var cbTitle: CheckBox
    private lateinit var cbArtist: CheckBox
    private lateinit var cbNumber: CheckBox
    private lateinit var cbAlbum: CheckBox

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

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

    private fun check(text: String, on: Boolean) = CheckBox(this).apply {
        this.text = text
        isChecked = on
        setTextColor(scheme.text)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        buttonTintList = ColorStateList.valueOf(scheme.accent)
        setOnCheckedChangeListener { _, _ -> refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = scheme.page
        window.navigationBarColor = scheme.page
        album = intent.getStringExtra(EXTRA_ALBUM) ?: ""
        val ids = (intent.getLongArrayExtra(EXTRA_IDS) ?: LongArray(0)).toHashSet()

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
        top.addView(label(20f, scheme.text, true).apply { text = "Corregir todo el álbum" })
        root.addView(top)

        tvStatus = label(13f, scheme.muted).apply { setPadding(dp(20), dp(2), dp(20), dp(6)) }
        root.addView(tvStatus)

        val head = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), 0, dp(16), 0) }
        btnEdition = button("", false) { chooseEdition() }.apply {
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            visibility = View.GONE
        }
        head.addView(btnEdition, LinearLayout.LayoutParams(-1, -2))
        btnRetry = button("Reintentar", true) {}.apply { visibility = View.GONE }
        head.addView(btnRetry, LinearLayout.LayoutParams(-1, -2))
        btnItunes = button("Buscar en iTunes", false) { search(itunes = true) }.apply { visibility = View.GONE }
        head.addView(btnItunes, LinearLayout.LayoutParams(-1, -2))
        cbTitle = check("Títulos", true); cbArtist = check("Artistas", true)
        cbNumber = check("N.º de pista y año", true); cbAlbum = check("Nombre del álbum", false)
        fields = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        for (pair in listOf(cbTitle to cbArtist, cbNumber to cbAlbum)) {
            fields.addView(LinearLayout(this).apply {
                addView(pair.first, LinearLayout.LayoutParams(0, dp(40), 1f))
                addView(pair.second, LinearLayout.LayoutParams(0, dp(40), 1f))
            })
        }
        head.addView(fields)
        root.addView(head)

        root.addView(RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@AlbumFixActivity)
            adapter = this@AlbumFixActivity.adapter
            clipToPadding = false
            setPadding(dp(16), 0, dp(16), dp(12))
        }, LinearLayout.LayoutParams(-1, 0, 1f))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(4), dp(16), dp(8)) }
        btnApply = button("", true) { confirmApply() }.apply { visibility = View.GONE }
        btnRestore = button("Quitar las correcciones de este álbum", false) { confirmRestore() }.apply { visibility = View.GONE }
        bottom.addView(btnApply, LinearLayout.LayoutParams(-1, -2))
        bottom.addView(btnRestore, LinearLayout.LayoutParams(-1, -2))
        root.addView(bottom)
        setContentView(root)

        lifecycleScope.launch {
            tracks = withContext(Dispatchers.IO) {
                MediaRepository.sortForAlbum(MediaRepository.quickTracks(this@AlbumFixActivity).filter { it.id in ids })
            }
            if (tracks.isEmpty()) { finish(); return@launch }
            if (tracks.any { TagOverrides.get(this@AlbumFixActivity, it) != null }) btnRestore.visibility = View.VISIBLE
            queryAlbum = if (album.equals("Unknown Album", true)) "" else album
            val main = tracks.groupingBy { MediaRepository.splitArtists(it.artist).first() }.eachCount().maxByOrNull { it.value }
            // Si ningún artista domina, es un recopilatorio y se busca solo por el nombre
            queryArtist = main?.takeIf { it.value * 2 > tracks.size && !it.key.equals("Unknown Artist", true) }?.key ?: ""
            if (queryAlbum.isBlank()) {
                tvStatus.text = "Estas canciones no tienen álbum. Escribe cuál es para buscarlo."
                askQuery()
            } else search()
        }
    }

    override fun onStart() {
        super.onStart()
        MusicBrainz.onRetry = { n, total ->
            runOnUiThread { if (job?.isActive == true) tvStatus.text = "$baseStatus\nMusicBrainz está saturado; intento $n de $total" }
        }
    }

    override fun onStop() {
        MusicBrainz.onRetry = null
        super.onStop()
    }

    /* ---------------- Búsqueda ---------------- */

    private fun search(itunes: Boolean = false) {
        job?.cancel()
        val source = if (itunes) "iTunes" else "MusicBrainz"
        clear("Buscando \"$queryAlbum\" en $source…")
        job = lifecycleScope.launch {
            val found = if (itunes) MusicBrainz.searchItunes(queryAlbum, queryArtist) else MusicBrainz.searchReleases(queryAlbum, queryArtist)
            if (found.isEmpty()) {
                if (MusicBrainz.lastNetworkFailed) failed { search(itunes) }
                else tvStatus.text = "$source no encontró \"$queryAlbum\". Prueba con otro nombre."
                if (!itunes) btnItunes.visibility = View.VISIBLE
                btnEdition.text = "Buscar con otro nombre"
                btnEdition.visibility = View.VISIBLE
                return@launch
            }
            // Primero la edición cuyo número de canciones se parece más; que falten pesa más que que sobren
            releases = found.sortedBy { r ->
                val d = r.trackCount - tracks.size
                (if (d < 0) -d * 3.0 else d.toDouble()) +
                    (1 - AlbumMatcher.titleScore(queryAlbum, r.title)) * 20 + (if (r.official) 0.0 else 3.0)
            }
            load(releases.first())
        }
    }

    private fun failed(retry: () -> Unit) {
        tvStatus.text = MusicBrainz.failureMessage() + "."
        btnRetry.setOnClickListener { retry() }
        btnRetry.visibility = View.VISIBLE
    }

    private fun clear(status: String) {
        baseStatus = status
        tvStatus.text = status
        btnRetry.visibility = View.GONE
        btnItunes.visibility = View.GONE
        current = null; rows = emptyList(); shown = emptyList()
        btnEdition.visibility = View.GONE; fields.visibility = View.GONE; btnApply.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    private suspend fun load(r: MusicBrainz.Release) {
        clear("Leyendo las canciones de la edición…")
        val remote = MusicBrainz.releaseTracks(r.id)
        current = if (remote.any { it.disc > 1 }) r.withDiscs(remote.maxOf { it.disc }) else r
        btnEdition.text = editionLabel(r) + "\nToca para cambiar de edición"
        btnEdition.visibility = View.VISIBLE
        if (remote.isEmpty()) {
            if (!MusicBrainz.isItunes(r)) btnItunes.visibility = View.VISIBLE
            if (MusicBrainz.lastNetworkFailed) failed { job?.cancel(); job = lifecycleScope.launch { load(r) } }
            else tvStatus.text = "Esa edición no trae lista de canciones."
            return
        }
        val m = withContext(Dispatchers.Default) {
            AlbumMatcher.match(tracks.map { AlbumMatcher.Local(it.title, it.durationMs, it.trackNumber, it.discNumber) }, remote)
        }
        rows = tracks.mapIndexed { i, t -> Row(t, m[i]?.let { remote[it.remote] }, m[i]?.sure == true) }
        fields.visibility = View.VISIBLE
        refresh()
    }

    private fun editionLabel(r: MusicBrainz.Release) =
        listOf(r.title, r.artist, listOf(if (r.year.isBlank()) "" else "edición ${r.year}", if (r.country == "XW") "mundial" else if (r.country == "XE") "Europa" else r.country, r.format).filter { it.isNotBlank() }.joinToString(" "), "${r.trackCount} canciones")
            .filter { it.isNotBlank() }.joinToString(" · ")

    private fun chooseEdition() {
        if (releases.isEmpty()) { askQuery(); return }
        val names = releases.map { (if (it.id == current?.id) "✓ " else "") + editionLabel(it) + (if (it.note.isNotBlank()) " (${it.note})" else "") }.toMutableList()
        val onItunes = MusicBrainz.isItunes(releases.first())
        names += if (onItunes) "Buscar en MusicBrainz →" else "Buscar en iTunes →"
        MaterialAlertDialogBuilder(this)
            .setTitle("Tu álbum tiene ${tracks.size} canciones")
            .setItems(names.toTypedArray()) { _, i ->
                if (i >= releases.size) search(itunes = !onItunes)
                else { job?.cancel(); job = lifecycleScope.launch { load(releases[i]) } }
            }
            .setNeutralButton("Buscar otro nombre") { _, _ -> askQuery() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun askQuery() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), 0) }
        fun field(hint: String, value: String) = EditText(this).apply { this.hint = hint; setText(value); setSingleLine(); box.addView(this) }
        val a = field("Álbum", queryAlbum)
        val b = field("Artista (opcional)", queryArtist)
        MaterialAlertDialogBuilder(this)
            .setTitle("Buscar álbum")
            .setView(box)
            .setPositiveButton("Buscar") { _, _ ->
                queryAlbum = a.text.toString().trim(); queryArtist = b.text.toString().trim()
                if (queryAlbum.isNotBlank()) { releases = emptyList(); search() }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /* ---------------- Cambios ---------------- */

    private fun newArtist(r: Row): String? {
        val m = r.remote ?: return null
        val mine = MediaRepository.splitArtists(r.track.artist)
        // Si la canción ya trae esos artistas (y quizá más), no se quita nada
        val out = AlbumMatcher.newArtists(mine, m.artists) ?: return null
        // iTunes junta varios artistas en un texto ("A & B"): si ya los tienes separados, se quedan así
        val joined = AlbumMatcher.norm(m.artists.joinToString(" "))
        if (mine.size > 1 && mine.all { AlbumMatcher.norm(it) in joined }) return null
        return out.joinToString("; ")
    }

    private fun changes(r: Row): List<Change> {
        val t = r.track
        val out = mutableListOf<Change>()
        val y = discYear()
        val year = if (cbNumber.isChecked && t.year <= 0 && y > 0) Change("Año", "sin año", "$y") else null
        // El año es del disco, así que también vale para las canciones que no trae esta edición
        val m = r.remote ?: return listOfNotNull(year)
        if (cbTitle.isChecked && AlbumMatcher.worthTitle(t.title, m.title)) out += Change("Título", t.title, m.title)
        if (cbArtist.isChecked) newArtist(r)?.let { out += Change("Artista", t.artist, it) }
        if (cbNumber.isChecked) {
            val multi = (current?.discs ?: 1) > 1
            fun pos(d: Int, n: Int) = if (n <= 0) "sin número" else if (multi) "disco ${maxOf(d, 1)}, pista $n" else "$n"
            if (t.trackNumber != m.track || (multi && maxOf(t.discNumber, 1) != m.disc))
                out += Change("N.º de pista", pos(t.discNumber, t.trackNumber), pos(m.disc, m.track))
            year?.let { out += it }
        }
        val al = current?.title ?: ""
        if (cbAlbum.isChecked && al.isNotBlank() && AlbumMatcher.worthChange(t.album, al)) out += Change("Álbum", t.album, al)
        return out
    }

    private fun discYear() = current?.let { MusicBrainz.originalYear[it.id] ?: it.year.toIntOrNull() } ?: 0

    private fun active(r: Row) = changes(r).filter { it.label !in r.off }

    private fun selected() = rows.filter { it.on && active(it).isNotEmpty() }

    private fun refresh() {
        if (rows.isEmpty()) return
        val withChanges = rows.filter { changes(it).isNotEmpty() }
        val missing = rows.filter { it.remote == null }
        shown = withChanges.filter { it.remote != null } + missing
        val same = rows.size - shown.size
        val parts = mutableListOf<String>()
        parts += if (withChanges.size == 1) "1 con cambios" else "${withChanges.size} con cambios"
        if (same > 0) parts += if (same == 1) "1 ya está bien" else "$same ya están bien"
        if (missing.isNotEmpty()) parts += if (missing.size == 1) "1 no está en esta edición" else "${missing.size} no están en esta edición"
        tvStatus.text = parts.joinToString(" · ") + "\nToca un cambio para quitar solo ese. Tus archivos no se tocan."
        adapter.notifyDataSetChanged()
        refreshApply()
    }

    private fun refreshApply() {
        val n = selected().size
        btnApply.visibility = View.VISIBLE
        btnApply.isEnabled = n > 0
        btnApply.alpha = if (n > 0) 1f else 0.5f
        btnApply.text = if (n == 0) "Nada que aplicar" else if (n == 1) "Aplicar a 1 canción" else "Aplicar a $n canciones"
    }

    private fun confirmApply() {
        val sel = selected()
        if (sel.isEmpty()) return
        val al = current?.title ?: ""
        val left = if (cbAlbum.isChecked) rows.count { it.track.album != al && it !in sel } else 0
        if (left == 0) { apply(sel); return }
        MaterialAlertDialogBuilder(this)
            .setTitle("El álbum quedaría dividido")
            .setMessage("${sel.size} canciones pasarían a \"$al\" y $left se quedarían en \"$album\".\n\nPuedes cambiar también el nombre en las que faltan (solo el nombre del álbum).")
            .setPositiveButton("Cambiar en todas") { _, _ -> apply(sel, renameRest = true) }
            .setNeutralButton("Dividir") { _, _ -> apply(sel) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun apply(sel: List<Row>, renameRest: Boolean = false) {
        val rel = current ?: return
        val map = LinkedHashMap<AudioTrack, TagOverrides.Override?>()
        for (r in sel) {
            val m = r.remote
            val kinds = active(r).map { it.label }.toSet()
            val o = TagOverrides.get(this, r.track) ?: TagOverrides.Override(null, null, null)
            map[r.track] = o.copy(
                title = if (m != null && "Título" in kinds) m.title else o.title,
                artist = if ("Artista" in kinds) newArtist(r) else o.artist,
                album = if ("Álbum" in kinds) rel.title else o.album,
                track = if (m != null && "N.º de pista" in kinds) m.track else o.track,
                disc = if (m != null && "N.º de pista" in kinds) m.disc else o.disc,
                year = if ("Año" in kinds) discYear() else o.year
            )
        }
        if (renameRest) for (r in rows) if (r !in sel && r.track.album != rel.title)
            map[r.track] = (TagOverrides.get(this, r.track) ?: TagOverrides.Override(null, null, null)).copy(album = rel.title)
        btnApply.isEnabled = false
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                TagOverrides.setAll(this@AlbumFixActivity, map)
                // La portada elegida se guarda por nombre de álbum: que siga al nombre nuevo
                if (cbAlbum.isChecked && !AlbumCovers.has(this@AlbumFixActivity, rel.title))
                    AlbumCovers.find(this@AlbumFixActivity, album)?.let { AlbumCovers.save(this@AlbumFixActivity, rel.title, it.readBytes()) }
            }
            val moved = rows.all { (map[it.track]?.album ?: it.track.album).equals(rel.title, true) }
            done(if (moved) rel.title else album, if (map.size == 1) "1 canción corregida" else "${map.size} canciones corregidas")
        }
    }

    private fun confirmRestore() {
        MaterialAlertDialogBuilder(this)
            .setTitle("¿Quitar las correcciones?")
            .setMessage("Las canciones de este álbum vuelven a mostrar los datos que traen sus archivos. Incluye las que corregiste una por una.")
            .setPositiveButton("Quitar") { _, _ ->
                lifecycleScope.launch {
                    val name = withContext(Dispatchers.IO) {
                        TagOverrides.setAll(this@AlbumFixActivity, tracks.associateWith { null })
                        val ids = tracks.map { it.id }.toHashSet()
                        MediaRepository.quickTracks(this@AlbumFixActivity).filter { it.id in ids }
                            .groupingBy { it.album }.eachCount().maxByOrNull { it.value }?.key ?: album
                    }
                    done(name, "Se restauraron los datos de los archivos")
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun done(name: String, msg: String) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_ALBUM, name).putExtra(EXTRA_MSG, msg))
        finish()
    }

    /* ---------------- Lista ---------------- */

    private inner class RowAdapter : RecyclerView.Adapter<RowAdapter.VH>() {
        inner class VH(val box: LinearLayout) : RecyclerView.ViewHolder(box)

        override fun getItemCount() = shown.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = VH(LinearLayout(this@AlbumFixActivity).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(scheme.surface) }
            setPadding(dp(8), dp(10), dp(14), dp(10))
            layoutParams = RecyclerView.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        })

        override fun onBindViewHolder(h: VH, position: Int) {
            val r = shown[position]
            h.box.removeAllViews()
            val list = changes(r)
            val cb = CheckBox(this@AlbumFixActivity).apply {
                isChecked = r.on && list.isNotEmpty()
                isClickable = false
                buttonTintList = ColorStateList.valueOf(if (isChecked) scheme.accent else scheme.muted)
                visibility = if (list.isEmpty()) View.INVISIBLE else View.VISIBLE
            }
            h.box.addView(cb)
            val col = LinearLayout(this@AlbumFixActivity).apply { orientation = LinearLayout.VERTICAL }
            col.addView(label(15f, scheme.text, true).apply { text = r.track.title })
            if (r.remote == null) {
                col.addView(label(13f, scheme.muted).apply { text = if (list.isEmpty()) "No está en esta edición; se queda igual" else "No está en esta edición; solo se le pone el año" })
            }
            if (list.isNotEmpty()) {
                for (c in list) col.addView(label(13f, scheme.muted).apply {
                    val s = SpannableStringBuilder("${c.label}: ${c.before} → ")
                    val from = s.length
                    s.append(c.after)
                    val off = c.label in r.off
                    if (off) s.setSpan(android.text.style.StrikethroughSpan(), 0, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    else s.setSpan(ForegroundColorSpan(scheme.accent), from, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    text = s
                    alpha = if (off) 0.6f else 1f
                    setPadding(0, dp(5), 0, dp(5))
                    setOnClickListener {
                        if (!r.off.add(c.label)) r.off.remove(c.label)
                        val p = shown.indexOf(r)
                        if (p >= 0) notifyItemChanged(p)
                        refreshApply()
                    }
                })
                if (!r.sure && r.remote != null) col.addView(label(12f, android.graphics.Color.parseColor("#FFB74D")).apply {
                    text = "Revisar: no estoy seguro de que sea la misma (${time(r.track.durationMs)} contra ${time(r.remote.durationMs)})"
                    setPadding(0, dp(4), 0, 0)
                })
            }
            h.box.addView(col, LinearLayout.LayoutParams(0, -2, 1f))
            h.box.setOnClickListener(if (list.isEmpty()) null else View.OnClickListener {
                r.on = !r.on
                val p = shown.indexOf(r)
                if (p >= 0) notifyItemChanged(p)
                refreshApply()
            })
        }
    }

    private fun time(ms: Long) = if (ms <= 0) "?" else "%d:%02d".format(ms / 60000, ms / 1000 % 60)
}
