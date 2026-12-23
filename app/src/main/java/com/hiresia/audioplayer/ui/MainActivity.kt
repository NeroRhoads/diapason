package com.hiresia.audioplayer.ui

import android.Manifest
import android.content.Intent
import android.content.res.ColorStateList
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.widget.EditText
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.TextViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.CustomTarget
import com.bumptech.glide.request.transition.Transition
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.view.KeyEvent
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.PopupMenu
import android.widget.TextView
import com.hiresia.audioplayer.engine.LiveLyricsManager
import com.hiresia.audioplayer.engine.WaveformCache
import com.hiresia.audioplayer.repository.EffectiveVolumeType
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.hiresia.audioplayer.CrashLog
import com.hiresia.audioplayer.R
import com.hiresia.audioplayer.database.HiresiaLibraryDatabase
import com.hiresia.audioplayer.databinding.ActivityMainBinding
import com.hiresia.audioplayer.databinding.BottomSheetAddQueueBinding
import com.hiresia.audioplayer.databinding.DialogLibraryFoldersBinding
import com.hiresia.audioplayer.databinding.DialogQuickTracksBinding
import com.hiresia.audioplayer.databinding.DialogScanLoadingBinding
import com.hiresia.audioplayer.engine.AudioPlayerController
import com.hiresia.audioplayer.engine.PlaybackState
import com.hiresia.audioplayer.engine.QueueManager
import com.hiresia.audioplayer.engine.RepeatMode
import com.hiresia.audioplayer.model.Album
import com.hiresia.audioplayer.model.Artist
import com.hiresia.audioplayer.model.AudioTrack
import com.hiresia.audioplayer.model.FolderItem
import com.hiresia.audioplayer.model.QueueGroup
import com.hiresia.audioplayer.model.QueueGroupType
import com.hiresia.audioplayer.model.UserPlaylist
import com.hiresia.audioplayer.repository.AppLanguageManager
import com.hiresia.audioplayer.repository.AppLanguageManager.tr
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.FolderSortOrder
import com.hiresia.audioplayer.repository.MediaRepository
import com.hiresia.audioplayer.repository.AlbumCovers
import com.hiresia.audioplayer.repository.AutoLists
import android.widget.LinearLayout
import com.hiresia.audioplayer.repository.MusicBrainz
import com.hiresia.audioplayer.repository.TagOverrides
import com.hiresia.audioplayer.repository.StoragePathUtils
import com.hiresia.audioplayer.ui.QueueGroupAdapter
import com.hiresia.audioplayer.usb.UsbAudioDeviceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var trackAdapter: TrackAdapter
    private lateinit var searchAdapter: TrackAdapter
    private lateinit var albumAdapter: AlbumAdapter
    private lateinit var artistAdapter: ArtistAdapter
    private lateinit var folderAdapter: FolderAdapter
    private lateinit var playlistAdapter: PlaylistAdapter
    private lateinit var playlistTrackAdapter: TrackAdapter
    private lateinit var queueGroupAdapter: QueueGroupAdapter
    private lateinit var likedAdapter: LikedTrackAdapter
    private lateinit var recentTrackAdapter: RecentTrackAdapter
    private lateinit var homeRecentCarouselAdapter: HomeRecentCarouselAdapter
    private lateinit var homeAlbumCarouselAdapter: HomeAlbumCarouselAdapter
    private lateinit var homeArtistCarouselAdapter: HomeArtistCarouselAdapter
    private lateinit var liveLyricsAdapter: LiveLyricsAdapter
    private var currentLyricsTrackId: Long? = null
    // Diapasón: ajuste de tiempo de la letra por canción (positivo = la letra va antes)
    private var lyricOffsetMs = 0L
    private var waveTrackId: Long? = null
    private var artistLineTrackId: Long? = null
    private var artistLineAlbum: String? = null
    private var lyricsResultToastPending = false

    private fun lyricOffsetKey(t: AudioTrack) = t.rawPath.ifEmpty { t.path }
    private fun getLyricOffset(t: AudioTrack): Long =
        getSharedPreferences("letras_ajuste", MODE_PRIVATE).getLong(lyricOffsetKey(t), 0L)

    private fun chooseLyricsVersion(t: AudioTrack) {
        Toast.makeText(this, "Buscando versiones de la letra en LRCLIB…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { LiveLyricsManager.searchSyncedCandidates(t) }
            if (list.isEmpty()) {
                val msg = if (LiveLyricsManager.lastNetworkFailed) "No se pudo conectar con LRCLIB; revisa tu conexión"
                          else "No hay letras sincronizadas para esta canción"
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                return@launch
            }
            val mine = formatDuration(t.durationMs)
            val labels = list.map { c ->
                val d = formatDuration(c.durationSec * 1000L)
                val diff = if (t.durationMs > 0) c.durationSec - (t.durationMs / 1000).toInt() else 0
                val tag = when {
                    t.durationMs <= 0 -> ""
                    Math.abs(diff) <= 2 -> "  ✓ misma duración"
                    else -> "  (" + (if (diff > 0) "+" else "") + diff + " s)"
                }
                "${c.album} · $d$tag"
            }.toTypedArray()
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("Versiones de la letra (tu canción dura $mine)")
                .setItems(labels) { _, i ->
                    LiveLyricsManager.applyChosenLyrics(this@MainActivity, t, list[i].synced)
                    currentLyricsTrackId = null
                    Toast.makeText(this@MainActivity, "Letra aplicada: ${list[i].album}", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
            Toast.makeText(this@MainActivity, "Se encontraron ${list.size} versiones", Toast.LENGTH_SHORT).show()
        }
    }

    /** Diapasón: "Artista · Álbum" en la pantalla de reproducción; cada parte abre su pantalla. */
    private fun bindArtistAlbumLine(t: AudioTrack) {
        val artistName = t.artist
        val hasAlbum = t.album.isNotBlank() && !t.album.equals("Unknown Album", true)
        val text = if (hasAlbum) "$artistName · ${t.album}" else artistName
        val sp = android.text.SpannableString(text)
        fun link(start: Int, end: Int, onClick: () -> Unit) {
            sp.setSpan(object : android.text.style.ClickableSpan() {
                override fun onClick(widget: View) { onClick() }
                override fun updateDrawState(ds: android.text.TextPaint) { ds.isUnderlineText = false }
            }, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        link(0, artistName.length) {
            val key = MediaRepository.splitArtists(artistName).firstOrNull() ?: artistName
            val tracks = MediaRepository.sortForArtist(allTracks.filter { MediaRepository.trackHasArtist(it, key) })
            if (tracks.isEmpty()) return@link
            hideNowPlayingSheet()
            val albums = tracks.map { it.album.lowercase() }.distinct().size
            openCollectionDetail(key, AppLanguageManager.formatAlbumsCount(albums),
                tracks.firstNotNullOfOrNull { it.albumArtUri }, tracks, kind = "artist", artistKey = key)
        }
        if (hasAlbum) link(artistName.length + 3, text.length) {
            val tracks = MediaRepository.sortForAlbum(allTracks.filter { it.album.equals(t.album, ignoreCase = true) })
            if (tracks.isEmpty()) return@link
            hideNowPlayingSheet()
            openCollectionDetail(t.album, artistName, tracks.firstNotNullOfOrNull { it.albumArtUri }, tracks, kind = "album")
        }
        binding.tvNowPlayingArtist.text = sp
        binding.tvNowPlayingArtist.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        binding.tvNowPlayingArtist.highlightColor = android.graphics.Color.TRANSPARENT
        binding.tvNowPlayingArtist.isSingleLine = true
        binding.tvNowPlayingArtist.ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private fun updateQuickCardCounts() {
        updateAutoCardCounts()
        val liked = allTracks.count { it.isLiked }
        val hr = allTracks.count { MediaRepository.isHiRes(it) }
        binding.tvQuickDisukaiSub.text = if (liked == 1) "1 canción" else "$liked canciones"
        binding.tvQuickHiResSub.text = when (hr) { 0 -> "Ninguna aún"; 1 -> "1 canción"; else -> "$hr canciones" }
    }

    private fun openKaraoke() {
        val lyrics = liveLyricsAdapter.getLyrics()
        if (lyrics.none { it.synced }) {
            Toast.makeText(this, "Esta canción no tiene letra sincronizada para el karaoke", Toast.LENGTH_SHORT).show()
            binding.ivNowPlayingCover.performClick()
            return
        }
        startActivity(Intent(this, KaraokeActivity::class.java).putExtra(KaraokeActivity.EXTRA_ACCENT, npAccent()))
    }

    private fun openAutoList(title: String, subtitle: String, emptyMsg: String, build: (List<AudioTrack>) -> List<AudioTrack>) {
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) { build(allTracks) }
            if (list.isEmpty()) Toast.makeText(this@MainActivity, emptyMsg, Toast.LENGTH_LONG).show()
            else openCollectionDetail(title, subtitle, null, list, kind = "lista")
        }
    }

    private fun updateListeningCard() {
        lifecycleScope.launch {
            val ms = withContext(Dispatchers.IO) {
                val zone = java.time.ZoneId.systemDefault(); val today = java.time.LocalDate.now(zone)
                val r = com.hiresia.audioplayer.repository.ListeningStats.range(com.hiresia.audioplayer.repository.ListeningStats.Span.WEEK, 0, today, today)
                com.hiresia.audioplayer.repository.PlayHistory.totalMs(this@MainActivity, r.millis(zone))
            }
            binding.tvListeningSub.text = if (ms < 60_000) "Lo que más escuchas" else "Esta semana: " + com.hiresia.audioplayer.repository.ListeningStats.time(ms)
        }
    }

    private fun openArtist(key: String) {
        val tracks = MediaRepository.sortForArtist(allTracks.filter { MediaRepository.trackHasArtist(it, key) })
        if (tracks.isEmpty()) { Toast.makeText(this, "Ya no tienes canciones de $key", Toast.LENGTH_SHORT).show(); return }
        openCollectionDetail(key, AppLanguageManager.formatAlbumsCount(tracks.map { it.album.lowercase() }.distinct().size),
            tracks.firstNotNullOfOrNull { it.albumArtUri }, tracks, kind = "artist", artistKey = key)
    }

    private fun openAlbum(name: String) {
        val tracks = MediaRepository.sortForAlbum(allTracks.filter { it.album.equals(name, ignoreCase = true) })
        if (tracks.isEmpty()) { Toast.makeText(this, "Ese álbum ya no está en tu biblioteca", Toast.LENGTH_SHORT).show(); return }
        openCollectionDetail(tracks.first().album, tracks.first().artist, tracks.firstNotNullOfOrNull { it.albumArtUri }, tracks, kind = "album")
    }

    private fun updateAutoCardCounts() {
        updateListeningCard()
        lifecycleScope.launch {
            val n = withContext(Dispatchers.IO) {
                listOf(AutoLists.mostPlayed(this@MainActivity, allTracks), AutoLists.dailyMix(this@MainActivity, allTracks), AutoLists.forgotten(allTracks)).map { it.size }
            }
            fun txt(c: Int) = when (c) { 0 -> "Aún vacía"; 1 -> "1 canción"; else -> "$c canciones" }
            binding.tvAutoMostSub.text = txt(n[0])
            binding.tvAutoMixSub.text = txt(n[1])
            binding.tvAutoOldSub.text = txt(n[2])
        }
    }

    private fun openHiResList(play: Boolean) {
        val tracks = allTracks.filter { MediaRepository.isHiRes(it) }
            .sortedWith(compareBy<AudioTrack>({ it.artist.lowercase() }, { it.album.lowercase() }, { it.discNumber }, { it.trackNumber }))
        if (tracks.isEmpty()) {
            Toast.makeText(this, "Aún no tienes música Hi-Res (más de 16 bits o más de 48 kHz)", Toast.LENGTH_LONG).show()
            return
        }
        if (play) {
            AudioPlayerController.setPlaylist(tracks, 0, groupName = "Hi-Res")
            return
        }
        openCollectionDetail("Hi-Res", "Alta resolución", null, tracks, kind = "lista")
    }

    private fun showLyricOffsetDialog(t: AudioTrack) {
        val prefs = getSharedPreferences("letras_ajuste", MODE_PRIVATE)
        var value = prefs.getLong(lyricOffsetKey(t), 0L)
        val dp = resources.displayMetrics.density
        val label = TextView(this).apply {
            textSize = 16f
            gravity = android.view.Gravity.CENTER
            setPadding(0, (8 * dp).toInt(), 0, (12 * dp).toInt())
        }
        fun describe() {
            label.text = when {
                value > 0 -> "La letra sale %.1f s antes".format(value / 1000.0)
                value < 0 -> "La letra sale %.1f s después".format(-value / 1000.0)
                else -> "Sin ajuste"
            }
        }
        fun apply(v: Long) {
            value = v.coerceIn(-10_000L, 10_000L)
            prefs.edit().putLong(lyricOffsetKey(t), value).apply()
            if (AudioPlayerController.playbackState.value.currentTrack?.id == t.id) lyricOffsetMs = value
            describe()
        }
        fun btn(text: String, onClick: () -> Unit) = com.google.android.material.button.MaterialButton(this).apply {
            this.text = text
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (4 * dp).toInt(); marginEnd = (4 * dp).toInt()
            }
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(btn("Después") { apply(value - 250) })
            addView(btn("Antes") { apply(value + 250) })
        }
        val hint = TextView(this).apply {
            text = "Si la letra va atrasada respecto a la música, toca \"Antes\". Cada toque mueve 0.25 s y se guarda para esta canción."
            textSize = 13f
            setPadding(0, (12 * dp).toInt(), 0, 0)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * dp).toInt()
            setPadding(pad, (8 * dp).toInt(), pad, 0)
            addView(label); addView(row); addView(hint)
        }
        describe()
        MaterialAlertDialogBuilder(this)
            .setTitle("Ajustar tiempo de la letra")
            .setView(box)
            .setPositiveButton("Listo", null)
            .setNeutralButton("Restablecer") { _, _ -> apply(0L) }
            .show()
    }
    private val selectedNewPlaylistTracks = mutableListOf<AudioTrack>()
    private var currentOpenedPlaylist: UserPlaylist? = null
    private var currentOpenedCollectionTitle: String? = null
    // Diapasón: álbum/artista abierto
    private var currentCollectionKind = ""
    private var currentCollectionArtistKey = ""
    private var currentCollectionTracks: List<AudioTrack> = emptyList()
    private var currentCollectionSubtitle = ""
    private var collectionFromLibrary = false
    private var heroAutoSlideJob: kotlinx.coroutines.Job? = null

    private var isUserTrackingSeekBar = false
    private var allTracks = listOf<AudioTrack>()
    private var currentHeroTrack: AudioTrack? = null

    /** Diapasón: álbum o artista sugerido en el Inicio; si es null, la sugerencia es currentHeroTrack. */
    private class HeroCollection(val kind: String, val title: String, val subtitle: String, var cover: Any?, val tracks: List<AudioTrack>)
    private var heroCollection: HeroCollection? = null
    private val heroPhotoTried = mutableSetOf<String>()

    private fun randomHeroCollection(): HeroCollection? {
        val last = heroCollection?.title
        val byAlbum = {
            allTracks.filter { it.album.isNotBlank() && !it.album.equals("Unknown Album", true) }
                .groupBy { it.album.lowercase() }.values.filter { it.size >= 3 && it.first().album != last }.randomOrNull()?.let { l ->
                    val names = l.map { MediaRepository.splitArtists(it.artist).firstOrNull() ?: it.artist }.groupingBy { it }.eachCount()
                    val main = names.maxByOrNull { it.value }!!
                    val who = if (main.value * 2 >= l.size) main.key else "Varios artistas"
                    HeroCollection("album", l.first().album, "$who · ${AppLanguageManager.formatSongsCount(l.size)}",
                        l.firstNotNullOfOrNull { it.albumArtUri }, MediaRepository.sortForAlbum(l))
                }
        }
        val byArtist = {
            allTracks.filter { it.artist.isNotBlank() && !it.artist.equals("Unknown Artist", true) }
                .flatMap { t -> MediaRepository.splitArtists(t.artist).map { it to t } }
                .groupBy({ it.first.lowercase() }, { it }).values.filter { it.size >= 3 && it.first().first != last }.randomOrNull()?.let { l ->
                    val tracks = MediaRepository.sortForArtist(l.map { it.second }.distinctBy { it.id })
                    val albums = tracks.map { it.album.lowercase() }.distinct().size
                    HeroCollection("artist", l.first().first,
                        "${AppLanguageManager.formatAlbumsCount(albums)} · ${AppLanguageManager.formatSongsCount(tracks.size)}",
                        MusicBrainz.cachedPhoto(this, l.first().first) ?: tracks.firstNotNullOfOrNull { it.albumArtUri }, tracks)
                }
        }
        return if (kotlin.random.Random.nextBoolean()) byAlbum() ?: byArtist() else byArtist() ?: byAlbum()
    }

    /** Busca la foto del artista sugerido, o una más grande si la guardada es de las antiguas (320 px). */
    private fun improveHeroPhoto(h: HeroCollection) {
        if (h.kind != "artist" || !AudioSettingsRepository.isArtistPhotosEnabled || !heroPhotoTried.add(h.title)) return
        val f = h.cover as? java.io.File
        if (f != null) {
            if (MusicBrainz.isCustomPhoto(this, h.title)) return
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            if (o.outWidth > 400) return
        }
        lifecycleScope.launch {
            val photo = MusicBrainz.fetchArtistPhoto(this@MainActivity, h.title, refresh = true) ?: return@launch
            h.cover = photo
            if (heroCollection === h) bindHeroMixTrackUi(currentHeroTrack, animateDirection = 0)
        }
    }

    private fun openHero() {
        val h = heroCollection
        if (h != null) {
            openCollectionDetail(h.title, if (h.kind == "artist") h.subtitle.substringBefore(" · ") else h.subtitle.substringBeforeLast(" · "),
                h.tracks.firstNotNullOfOrNull { it.albumArtUri }, h.tracks, kind = h.kind, artistKey = if (h.kind == "artist") h.title else "")
            return
        }
        val t = currentHeroTrack ?: return
        if (t.album.isBlank() || t.album.equals("Unknown Album", true)) return
        val tracks = MediaRepository.sortForAlbum(allTracks.filter { it.album.equals(t.album, ignoreCase = true) })
        if (tracks.isNotEmpty()) openCollectionDetail(t.album, t.artist, tracks.firstNotNullOfOrNull { it.albumArtUri }, tracks, kind = "album")
    }

    private fun playHeroCollection(h: HeroCollection, shuffle: Boolean) {
        AudioPlayerController.setPlaylist(if (shuffle) h.tracks.shuffled() else h.tracks, 0, groupName = h.title,
            kind = if (h.kind == "artist") "Artista" else "Álbum")
    }

    private var displayedTrackId: Long = -1L
    private var displayedLiked: Boolean? = null
    private var displayedIsPlaying: Boolean? = null
    private var displayedRepeatMode: RepeatMode? = null
    private var displayedShuffle: Boolean? = null
    private var displayedOutputDevice: String? = null
    private var displayedBitPerfect: Boolean? = null
    private var displayedDsp: String? = "inicio"
    private var displayedPositionSec: Long = -1L
    private var lastAppliedPaletteIndex: Int = -1
    private var lastAppliedThemeMode: Int = -1
    private var lastAppliedLanguage: String = ""
    private var nowPlayingTopBarColor: Int? = null
    private var nowPlayingBottomBarColor: Int? = null

    enum class LibraryTab {
        LAGU, ALBUM, ARTIS, FOLDER
    }

    enum class MainNavTab {
        BERANDA, ANTREAN, CARI, PUSTAKA
    }

    private var currentNavTab = MainNavTab.BERANDA
    private var currentLibraryTab = LibraryTab.LAGU
    private var currentFolderPath = "ROOT"
    private val folderBackStack = ArrayDeque<String>()
    private var currentFolderSortOrder = FolderSortOrder.NAME_ASC

    private val pickPlaylistCoverLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null && currentOpenedPlaylist != null) {
            val pl = currentOpenedPlaylist!!
            val db = HiresiaLibraryDatabase.getInstance(this)
            db.updatePlaylistCover(pl.id, uri.toString())
            currentOpenedPlaylist = db.getPlaylistById(pl.id)
            currentOpenedPlaylist?.let { refreshPlaylistDetailUi(it) }
            loadPlaylists()
            Toast.makeText(this, "Portada de la lista actualizada", Toast.LENGTH_SHORT).show()
        }
    }

    // Diapasón: lo que se tocó en "Tu música"
    private val listeningLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val name = res.data?.getStringExtra(ListeningActivity.EXTRA_NAME) ?: return@registerForActivityResult
        if (res.data?.getStringExtra(ListeningActivity.EXTRA_KIND) == "artist") openArtist(name) else openAlbum(name)
    }

    // Diapasón: al volver de "Corregir todo el álbum"
    private val albumFixLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val data = res.data
        if (res.resultCode != RESULT_OK || data == null) return@registerForActivityResult
        val name = data.getStringExtra(AlbumFixActivity.EXTRA_ALBUM) ?: ""
        val msg = data.getStringExtra(AlbumFixActivity.EXTRA_MSG) ?: "Datos guardados"
        if (currentOpenedCollectionTitle == null || currentCollectionKind != "album" || name.isBlank()) {
            reloadLibraryAfterCorrection(msg)
        } else {
            currentOpenedCollectionTitle = name
            binding.tvPlaylistDetailTitle.text = name
            reloadCollectionAfterCoverChange(msg)
        }
        MediaRepository.libraryDirty = true // el Inicio también se actualiza
    }

    // Diapasón: foto de artista elegida de la galería
    private var pendingPhotoArtist = ""
    private val pickArtistPhotoLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        val name = pendingPhotoArtist
        pendingPhotoArtist = ""
        if (uri != null && name.isNotBlank()) saveArtistPhoto(name, uri)
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissions ->
        val granted = permissions.entries.all { it.value }
        if (granted) {
            loadMediaLibrary()
        } else {
            Toast.makeText(this, "Se necesita permiso de almacenamiento para leer tus canciones", Toast.LENGTH_LONG).show()
            loadMediaLibrary()
        }
    }

    private val openAudioFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            importAudioFolder(treeUri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AudioSettingsRepository.init(this)
        AudioSettingsRepository.applyThemeMode()
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        AudioPlayerController.init(this)

        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        binding.layoutMiniPlayer.visibility = View.GONE

        setupBottomNavigation()
        setupAdapters()
        setupHomeInteractions()
        setupQueueInteractions()
        setupLibraryTabs()
        setupSearch()
        setupNowPlayingSheet()
        setupMiniPlayer()
        setupFolderControls()
        observePlaybackState()
        observeUsbDac()
        observeVolume()
        setupBackNavigation()

        checkPermissionsAndLoad()
        handleUsbIntent(intent)
        handleIncomingAudioIntent(intent)
        handleWidgetIntent(intent)
        binding.root.post { maybeShowFirstLaunchAboutPopup() }
        if (savedInstanceState == null) CrashLog.showIfAny(this)
    }

    private fun maybeShowFirstLaunchAboutPopup() {
        if (isFinishing || isDestroyed) return
        val versionName = try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
        // Diapasón: la bienvenida solo sale en la primera instalación, no en cada actualización
        if (!AudioSettingsRepository.lastSeenWelcomeVersion.isNullOrEmpty()) return
        AudioSettingsRepository.lastSeenWelcomeVersion = versionName

        val title = tr(
            "Selamat Datang di Hiresia v$versionName",
            "Bienvenido a Diapasón v$versionName"
        )
        val message = tr(
            "Mesin Audio Native Hi-Res Bit-Perfect\n" +
                "Dikembangkan oleh RyntDev · Lisensi MIT\n\n" +
                "• Direct USB DAC (UAC1/UAC2), DSD & DoP 1.1\n" +
                "• 64-Bit Parametric EQ, Crossfeed & ReplayGain\n" +
                "• 100% gratis, offline, dan bebas iklan\n\n" +
                "Suka dengan Hiresia? Anda bisa mendukung pengembangan aplikasi ini kapan saja!",
            "Reproductor Hi-Res con salida Bit-Perfect a tu DAC USB.\n\n" +
                "• DAC USB directo (UAC1/UAC2), DSD y DoP 1.1\n" +
                "• Ecualizador paramétrico de 64 bits, Crossfeed y ReplayGain\n" +
                "• Sin anuncios ni cuentas\n\n" +
                "Para empezar, elige la carpeta donde guardas tu música."
        )

        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(tr("Pindai Folder", "Escanear carpeta")) { _, _ ->
                try {
                    openAudioFolderLauncher.launch(null)
                } catch (_: Exception) {}
            }
            .show()
    }

    private var lastHideShort: Boolean? = null

    override fun onResume() {
        super.onResume()
        val hs = AudioSettingsRepository.isHideShortTracksEnabled
        if ((lastHideShort != null && lastHideShort != hs) || MediaRepository.libraryDirty) {
            MediaRepository.libraryDirty = false
            loadMediaLibrary()
        }
        lastHideShort = hs
        updateListeningCard()
        updateHomeGreeting()
        UsbAudioDeviceManager.setCurrentActivity(this)
        if (UsbAudioDeviceManager.connectedDac.value == null) {
            UsbAudioDeviceManager.scanForAudioDevices()
        }
        val curPalette = AudioSettingsRepository.paletteIndex
        val curTheme = AudioSettingsRepository.themeMode
        val curLang = AudioSettingsRepository.appLanguage
        if (lastAppliedPaletteIndex != curPalette ||
            lastAppliedThemeMode != curTheme ||
            lastAppliedLanguage != curLang
        ) {
            lastAppliedPaletteIndex = curPalette
            lastAppliedThemeMode = curTheme
            lastAppliedLanguage = curLang
            applyDynamicThemeAndAccent()
        } else {
            syncSystemBarColors()
            binding.tvNowPlayingEqText.text = if (AudioSettingsRepository.isGraphicEqEnabled) {
                AppLanguageManager.translateString(AudioSettingsRepository.activeEqPresetName)
            } else {
                "Apagado"
            }
        }
        startHeroAutoSlideTimer()
    }

    override fun onPause() {
        super.onPause()
        heroAutoSlideJob?.cancel()
        UsbAudioDeviceManager.setCurrentActivity(null)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUsbIntent(intent)
        handleIncomingAudioIntent(intent)
        handleWidgetIntent(intent)
    }

    /** Diapasón: al tocar el widget se abre la pantalla de reproducción. */
    private var openPlayerPending = false

    private fun handleWidgetIntent(intent: Intent?) {
        val key = com.hiresia.audioplayer.service.MediaWidgetProvider.EXTRA_OPEN_PLAYER
        if (intent?.getBooleanExtra(key, false) != true) return
        intent.removeExtra(key)
        if (AudioPlayerController.playbackState.value.currentTrack != null) binding.root.post { showNowPlayingSheet() }
        else openPlayerPending = true
    }

    /* -------------------------------------------------------------
    * Bottom Navigation (Beranda | Antrean | Cari | Pustaka)
    * ------------------------------------------------------------- */
    private fun setupBottomNavigation() {
        binding.btnNavBeranda.setOnClickListener { switchNavTab(MainNavTab.BERANDA) }
        binding.btnNavAntrean.setOnClickListener { switchNavTab(MainNavTab.ANTREAN) }
        binding.btnNavCari.setOnClickListener { switchNavTab(MainNavTab.CARI) }
        binding.btnNavPustaka.setOnClickListener { switchNavTab(MainNavTab.PUSTAKA) }
        switchNavTab(MainNavTab.BERANDA, animate = false)
    }

    private fun switchNavTab(tab: MainNavTab, animate: Boolean = true) {
        val targetView = when {
            tab == MainNavTab.BERANDA && (currentOpenedPlaylist != null || currentOpenedCollectionTitle != null) -> binding.viewPlaylistDetail
            tab == MainNavTab.BERANDA -> binding.viewHome
            tab == MainNavTab.ANTREAN -> binding.viewQueue
            tab == MainNavTab.CARI -> binding.viewSearch
            tab == MainNavTab.PUSTAKA -> binding.viewLibrary
            else -> binding.viewHome
        }
        if (animate && tab == currentNavTab && targetView.visibility == View.VISIBLE) {
            return
        }
        currentNavTab = tab

        val allPages = listOf(
            binding.viewHome,
            binding.viewPlaylistDetail,
            binding.viewQueue,
            binding.viewSearch,
            binding.viewLibrary,
            binding.viewDisukai,
            binding.viewTerakhir,
            binding.viewNewPlaylist
        )

        for (v in allPages) {
            v.animate().cancel()
            if (v == targetView) {
                if (v.visibility != View.VISIBLE) {
                    if (animate) {
                        v.alpha = 0f
                        v.translationY = 14f
                        v.visibility = View.VISIBLE
                        v.animate()
                            .alpha(1f)
                            .translationY(0f)
                            .setDuration(150)
                            .setInterpolator(android.view.animation.DecelerateInterpolator())
                            .start()
                    } else {
                        v.visibility = View.VISIBLE
                        v.alpha = 1f
                        v.translationY = 0f
                    }
                } else {
                    v.alpha = 1f
                    v.translationY = 0f
                }
            } else {
                v.visibility = View.GONE
                v.alpha = 1f
                v.translationY = 0f
            }
        }

        // Hide mini player on Antrean tab to match PDF design Page 4 & 5, or if no track loaded
        if (tab == MainNavTab.ANTREAN || AudioPlayerController.playbackState.value.currentTrack == null) {
            binding.layoutMiniPlayer.visibility = View.GONE
        } else {
            binding.layoutMiniPlayer.visibility = View.VISIBLE
        }

        // Floating Pill Bottom Navigation styling (Obsidian Gold vs Aegean vs Zest)
        val isObsidian = AudioSettingsRepository.isObsidianGold
        val isAegean = AudioSettingsRepository.paletteIndex == AudioSettingsRepository.PALETTE_C_AEGEAN
        val navBarBg = when {
            isObsidian -> android.graphics.Color.parseColor("#1C2023")
            isAegean -> android.graphics.Color.parseColor("#14263B")
            else -> android.graphics.Color.parseColor("#182E20")
        }
        val activePillBg = when {
            isObsidian -> android.graphics.Color.parseColor("#6DB3FF")
            isAegean -> android.graphics.Color.parseColor("#82C4FF")
            else -> android.graphics.Color.parseColor("#C8EE6B")
        }
        val activeFg = when {
            isObsidian -> android.graphics.Color.parseColor("#0B1A2B")
            isAegean -> android.graphics.Color.parseColor("#102033")
            else -> android.graphics.Color.parseColor("#142318")
        }
        val inactiveFg = when {
            isObsidian -> android.graphics.Color.parseColor("#D0D0D4")
            isAegean -> android.graphics.Color.parseColor("#E8EEF5")
            else -> android.graphics.Color.parseColor("#E8E6D9")
        }

        binding.layoutBottomNavigation.backgroundTintList = ColorStateList.valueOf(navBarBg)

        fun styleNavTab(
            container: android.widget.LinearLayout,
            icon: ImageView,
            label: TextView,
            isSelected: Boolean
        ) {
            val lp = container.layoutParams as android.widget.LinearLayout.LayoutParams
            if (isSelected) {
                lp.width = android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                lp.weight = 0f
                container.layoutParams = lp
                container.setBackgroundResource(R.drawable.bg_pill_lime)
                container.backgroundTintList = ColorStateList.valueOf(activePillBg)
                icon.setColorFilter(activeFg)
                icon.imageTintList = ColorStateList.valueOf(activeFg)
                label.setTextColor(activeFg)
                label.visibility = View.VISIBLE
            } else {
                lp.width = 0
                lp.weight = 1f
                container.layoutParams = lp
                container.background = null
                icon.setColorFilter(inactiveFg)
                icon.imageTintList = ColorStateList.valueOf(inactiveFg)
                label.visibility = View.GONE
            }
        }

        styleNavTab(binding.btnNavBeranda, binding.ivNavBeranda, binding.tvNavBeranda, tab == MainNavTab.BERANDA)
        styleNavTab(binding.btnNavAntrean, binding.ivNavAntrean, binding.tvNavAntrean, tab == MainNavTab.ANTREAN)
        styleNavTab(binding.btnNavCari, binding.ivNavCari, binding.tvNavCari, tab == MainNavTab.CARI)
        styleNavTab(binding.btnNavPustaka, binding.ivNavPustaka, binding.tvNavPustaka, tab == MainNavTab.PUSTAKA)

        if (tab == MainNavTab.BERANDA && currentOpenedPlaylist == null) {
            binding.viewHome.post { binding.viewHome.scrollTo(0, 0) }
        } else if (tab == MainNavTab.ANTREAN) {
            refreshQueueView()
        } else if (tab == MainNavTab.PUSTAKA) {
            refreshLibraryView()
        }
    }

    private fun applyDynamicThemeAndAccent() {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        val accent = scheme.accent
        val csl = android.content.res.ColorStateList.valueOf(accent)

        // Background and window bars matching active palette (or album edges when Now Playing is visible)
        if (AudioSettingsRepository.isObsidianGold) {
            binding.root.setBackgroundResource(R.drawable.bg_obsidian_ambient)
        } else {
            binding.root.setBackgroundColor(scheme.page)
        }
        syncSystemBarColors()
        binding.layoutNowPlayingSheet.setBackgroundColor(scheme.page)

        val surf2Csl = ColorStateList.valueOf(scheme.surface2)
        val textCsl = ColorStateList.valueOf(scheme.text)
        val onAccentCsl = ColorStateList.valueOf(scheme.onAccent)

        binding.btnTambahPlaylistEmpty.backgroundTintList = csl
        binding.btnTambahPlaylistEmpty.setTextColor(scheme.onAccent)
        binding.btnTambahPlaylistGrid.backgroundTintList = csl
        binding.btnTambahPlaylistGrid.setTextColor(scheme.onAccent)
        binding.btnBottomAddQueue.backgroundTintList = csl
        binding.btnBottomAddQueue.setTextColor(scheme.onAccent)
        binding.layoutQueueBottomActions.setBackgroundColor(
            if (AudioSettingsRepository.isObsidianGold) android.graphics.Color.TRANSPARENT else scheme.page
        )
        binding.btnMiniPlayPause.backgroundTintList = csl
        binding.btnMiniPlayPause.imageTintList = onAccentCsl
        binding.btnNowPlayingPlayPause.backgroundTintList = csl
        binding.btnNowPlayingPlayPause.imageTintList = onAccentCsl
        binding.sbNowPlaying.thumbTintList = csl
        binding.waveNowPlaying.setPlayedColor(accent)
        binding.tvLyricsBadge.setTextColor(accent)
        binding.layoutBitPerfectBadge.backgroundTintList = csl
        currentCoverAccent?.let { applyCoverAccentColors(it) }

        // Tint screen buttons & compound icons uniformly
        binding.btnDisukaiPlay.backgroundTintList = csl
        binding.btnDisukaiPlay.setTextColor(scheme.onAccent)
        TextViewCompat.setCompoundDrawableTintList(binding.btnDisukaiPlay, onAccentCsl)
        binding.btnCreatePlaylistConfirm.backgroundTintList = csl
        binding.btnCreatePlaylistConfirm.setTextColor(scheme.onAccent)
        binding.btnPlaylistPlay.backgroundTintList = csl
        binding.btnPlaylistPlay.setTextColor(scheme.onAccent)
        TextViewCompat.setCompoundDrawableTintList(binding.btnPlaylistPlay, onAccentCsl)
        binding.btnPlaylistShuffle.backgroundTintList = surf2Csl
        binding.btnPlaylistShuffle.setTextColor(scheme.text)
        TextViewCompat.setCompoundDrawableTintList(binding.btnPlaylistShuffle, textCsl)
        binding.btnPlaylistAddTracks.backgroundTintList = surf2Csl
        binding.btnPlaylistAddTracks.setTextColor(scheme.text)
        TextViewCompat.setCompoundDrawableTintList(binding.btnPlaylistAddTracks, textCsl)
        binding.btnDisukaiAddQueue.backgroundTintList = surf2Csl
        binding.btnDisukaiAddQueue.setTextColor(scheme.text)
        TextViewCompat.setCompoundDrawableTintList(binding.btnDisukaiAddQueue, textCsl)
        binding.btnFolderUp.imageTintList = csl
        binding.tvFolderBackLabel.setTextColor(accent)
        binding.tvFolderCurrentName.setTextColor(scheme.muted)
        val glassCsl = ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(scheme.surface, 182))
        binding.ivNowPlayingVolumeIcon.imageTintList = csl
        binding.ivNowPlayingEqIcon.imageTintList = csl
        binding.ivNowPlayingQueueIcon.imageTintList = csl
        binding.layoutAudioTelemetryPill.backgroundTintList = glassCsl
        binding.btnNowPlayingVolumeRow.backgroundTintList = glassCsl
        binding.btnNowPlayingEq.backgroundTintList = glassCsl
        binding.btnNowPlayingQueue.backgroundTintList = glassCsl
        binding.tvNowPlayingEqText.text = if (AudioSettingsRepository.isGraphicEqEnabled) {
            AppLanguageManager.translateString(AudioSettingsRepository.activeEqPresetName)
        } else {
            "Apagado"
        }

        // Apply selected language (Bahasa Indonesia / English) to all UI elements
        updateHomeGreeting()
        if (allTracks.isNotEmpty()) {
            val totalMs = allTracks.sumOf { it.durationMs }
            val hours = totalMs / (1000 * 60 * 60)
            binding.tvLibraryStats.text = AppLanguageManager.formatSongsHours(allTracks.size, hours)
        }
        binding.tvPlaylistDetailStats.text = AppLanguageManager.translateString(binding.tvPlaylistDetailStats.text.toString())
        binding.tvDisukaiCount.text = AppLanguageManager.translateString(binding.tvDisukaiCount.text.toString())
        binding.tvNewPlaylistTracksSubtitle.text = AppLanguageManager.translateString(binding.tvNewPlaylistTracksSubtitle.text.toString())
        binding.tvNowPlayingSubHeader.text = tr("Sedang diputar dari", "Reproduciendo desde")
        binding.tvNowPlayingPlaylistOrigin.text = AppLanguageManager.translateString(binding.tvNowPlayingPlaylistOrigin.text.toString())
        AppLanguageManager.applyLanguageToViewTree(binding.root)

        // Tint library top controls
        binding.btnTambahFolderPill.backgroundTintList = csl
        binding.ivTambahFolderIcon.imageTintList = ColorStateList.valueOf(scheme.onAccent)
        binding.tvTambahFolderText.setTextColor(scheme.onAccent)
        binding.btnLibrarySettings.imageTintList = ColorStateList.valueOf(scheme.text)

        // Tint Beranda (Home) Hero Mix, Lagu Disukai Banner, Sections, Queue & Carousels
        val isObsidian = AudioSettingsRepository.isObsidianGold
        val isAegean = AudioSettingsRepository.paletteIndex == AudioSettingsRepository.PALETTE_C_AEGEAN
        val heroBg = when {
            isObsidian -> android.graphics.Color.parseColor("#22201B")
            isAegean -> android.graphics.Color.parseColor("#14263B")
            else -> android.graphics.Color.parseColor("#1A3222")
        }
        val heroHighlight = when {
            isObsidian -> android.graphics.Color.parseColor("#6DB3FF")
            isAegean -> android.graphics.Color.parseColor("#82C4FF")
            else -> android.graphics.Color.parseColor("#C8EE6B")
        }
        val heroHighlightFg = when {
            isObsidian -> android.graphics.Color.parseColor("#0B1A2B")
            isAegean -> android.graphics.Color.parseColor("#102033")
            else -> android.graphics.Color.parseColor("#142318")
        }
        val heroSubCircle = when {
            isObsidian -> android.graphics.Color.parseColor("#35322A")
            isAegean -> android.graphics.Color.parseColor("#233E5C")
            else -> android.graphics.Color.parseColor("#2D4A35")
        }

        binding.tvHomeGreeting.setTextColor(scheme.muted)
        binding.tvHeaderPlaylist.setTextColor(scheme.text)
        binding.layoutHomeSettingsCircle.backgroundTintList = ColorStateList.valueOf(if (isObsidian) scheme.surface2 else scheme.surface)
        binding.btnHomeSettings.setColorFilter(scheme.text)
        binding.btnHomeSettings.imageTintList = ColorStateList.valueOf(scheme.text)

        binding.cardHomeHeroMix.setCardBackgroundColor(heroBg)
        binding.viewHeroMixScrim.setBackgroundResource(R.drawable.bg_hero_cover_edge_vignette)
        binding.btnHeroMixPlay.backgroundTintList = ColorStateList.valueOf(heroHighlight)
        binding.ivHeroMixPlayIcon.imageTintList = ColorStateList.valueOf(heroHighlightFg)
        binding.tvHeroMixPlayText.setTextColor(heroHighlightFg)
        binding.btnHeroMixShuffle.backgroundTintList = ColorStateList.valueOf(heroSubCircle)
        binding.ivHeroMixShuffleIcon.imageTintList = ColorStateList.valueOf(
            if (isObsidian) android.graphics.Color.parseColor("#6DB3FF") else android.graphics.Color.parseColor("#F6F7E8")
        )
        bindHeroMixTrackUi(currentHeroTrack, animateDirection = 0)

        // Lagu Disukai / Liked Songs Banner
        if (isObsidian) {
            binding.viewDisukaiBannerBg.baseColor = android.graphics.Color.parseColor("#FF5B3F")
            binding.viewDisukaiBannerBg.endColor = android.graphics.Color.parseColor("#FF3D68")
            binding.viewDisukaiBannerBg.arcColor = android.graphics.Color.parseColor("#33FF2E7E")
            binding.layoutQuickDisukaiIcon.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#F6F4EF"))
            binding.ivQuickDisukaiIcon.setColorFilter(android.graphics.Color.parseColor("#FF2E7E"))
            binding.ivQuickDisukaiIcon.imageTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#FF2E7E"))
            binding.btnQuickDisukaiPlay.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#0B1A2B"))
            binding.ivQuickDisukaiPlayIcon.imageTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#6DB3FF"))
            binding.btnQuickHiResPlay.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#F6F4EF"))
            binding.ivQuickHiResPlayIcon.imageTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#2C60AA"))
        } else {
            val disukaiBase = android.graphics.Color.parseColor("#DF6E46")
            val disukaiArc = android.graphics.Color.parseColor("#C95B34")
            binding.viewDisukaiBannerBg.baseColor = disukaiBase
            binding.viewDisukaiBannerBg.endColor = null
            binding.viewDisukaiBannerBg.arcColor = disukaiArc
            binding.layoutQuickDisukaiIcon.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#F5EEDC"))
            binding.ivQuickDisukaiIcon.setColorFilter(disukaiBase)
            binding.ivQuickDisukaiIcon.imageTintList = ColorStateList.valueOf(disukaiBase)
            binding.btnQuickDisukaiPlay.backgroundTintList = ColorStateList.valueOf(heroBg)
            binding.ivQuickDisukaiPlayIcon.imageTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#F6F7E8"))
            binding.btnQuickHiResPlay.backgroundTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#F6F4EF"))
            binding.ivQuickHiResPlayIcon.imageTintList = ColorStateList.valueOf(android.graphics.Color.parseColor("#2C60AA"))
        }

        // Queue "Now Playing" card styling (Champagne Gold pill card on Obsidian Gold)
        if (isObsidian) {
            binding.cardNowPlayingQueue.backgroundTintList = ColorStateList.valueOf(scheme.accent)
            binding.tvQueueNowPlayingTitle.setTextColor(scheme.onAccent)
            binding.tvQueueNowPlayingSubtitle.setTextColor(android.graphics.Color.parseColor("#4A4638"))
        } else {
            binding.cardNowPlayingQueue.backgroundTintList = ColorStateList.valueOf(scheme.surface)
            binding.tvQueueNowPlayingTitle.setTextColor(scheme.accent)
            binding.tvQueueNowPlayingSubtitle.setTextColor(scheme.muted)
        }
        binding.tvHeaderNowPlayingQueue.setTextColor(if (isObsidian) scheme.muted else scheme.accent)
        binding.tvHeaderNextQueue.setTextColor(if (isObsidian) scheme.muted else scheme.accent)

        // Section Titles & "Lihat semua" / "+ Baru"
        val seeAllColor = if (isObsidian) scheme.accent else scheme.text
        binding.tvHomeSectionTerakhir.setTextColor(scheme.text)
        binding.tvSeeAllTerakhir.setTextColor(seeAllColor)
        binding.tvHomeSectionAlbum.setTextColor(scheme.text)
        binding.tvSeeAllAlbum.setTextColor(seeAllColor)
        binding.tvHomeSectionArtis.setTextColor(scheme.text)
        binding.tvSeeAllArtis.setTextColor(seeAllColor)
        binding.tvHomeSectionPlaylist.setTextColor(scheme.text)
        binding.btnHomeNewPlaylist.backgroundTintList = ColorStateList.valueOf(if (isObsidian) scheme.accent else heroBg)
        binding.btnHomeNewPlaylist.setTextColor(if (isObsidian) scheme.onAccent else android.graphics.Color.parseColor("#F6F7E8"))
        binding.layoutEmptyPlaylistPlusCircle.backgroundTintList = ColorStateList.valueOf(scheme.surface)
        binding.ivEmptyPlaylistPlus.imageTintList = ColorStateList.valueOf(scheme.text)
        binding.tvEmptyPlaylistTitle.setTextColor(scheme.text)
        binding.tvEmptyPlaylistSub.setTextColor(scheme.muted)

        // Subpage backgrounds matching active palette
        if (isObsidian) {
            binding.viewPlaylistDetail.setBackgroundResource(R.drawable.bg_obsidian_ambient)
            binding.viewDisukai.setBackgroundResource(R.drawable.bg_obsidian_ambient)
            binding.viewTerakhir.setBackgroundResource(R.drawable.bg_obsidian_ambient)
            binding.viewNewPlaylist.setBackgroundResource(R.drawable.bg_obsidian_ambient)
        } else {
            binding.viewPlaylistDetail.setBackgroundColor(scheme.page)
            binding.viewDisukai.setBackgroundColor(scheme.page)
            binding.viewTerakhir.setBackgroundColor(scheme.page)
            binding.viewNewPlaylist.setBackgroundColor(scheme.page)
        }

        val currentTrack = AudioPlayerController.playbackState.value.currentTrack
        val placeholder = AudioSettingsRepository.getDefaultCoverResId()
        if (currentTrack == null || currentTrack.albumArtUri == null) {
            binding.ivNowPlayingCover.setImageResource(placeholder)
            binding.ivMiniCoverArt.setImageResource(placeholder)
            binding.ivQueueNowPlayingThumb.setImageResource(placeholder)
            applyNowPlayingBackdrop(null)
        }
        binding.ivNewPlaylistCover.setImageResource(placeholder)
        currentOpenedPlaylist?.let { refreshPlaylistDetailUi(it) }

        updateNowPlayingRepeatUi(AudioPlayerController.playbackState.value.repeatMode)
        if (::liveLyricsAdapter.isInitialized) {
            liveLyricsAdapter.notifyDataSetChanged()
        }
        if (::homeRecentCarouselAdapter.isInitialized) {
            homeRecentCarouselAdapter.notifyDataSetChanged()
            homeAlbumCarouselAdapter.notifyDataSetChanged()
            homeArtistCarouselAdapter.notifyDataSetChanged()
        }

        switchNavTab(currentNavTab, animate = false)
        selectLibraryTab(currentLibraryTab)

        trackAdapter.notifyDataSetChanged()
        playlistTrackAdapter.notifyDataSetChanged()
        searchAdapter.notifyDataSetChanged()
        playlistAdapter.notifyDataSetChanged()
        likedAdapter.notifyDataSetChanged()
        recentTrackAdapter.notifyDataSetChanged()
        albumAdapter.notifyDataSetChanged()
        artistAdapter.notifyDataSetChanged()
    }

    /* -------------------------------------------------------------
     * Home Screen (Page 1) 2x2 Grid & Playlists
     * ------------------------------------------------------------- */
    private fun setupHomeInteractions() {
        updateHomeGreeting()

        binding.btnHomeSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        // Hero Vinyl Mix Card: Swipe Left/Right for Random Track + Play & Shuffle
        var touchDownX = 0f
        var touchDownY = 0f
        binding.cardHomeHeroMix.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    touchDownX = ev.x
                    touchDownY = ev.y
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dx = kotlin.math.abs(ev.x - touchDownX)
                    val dy = kotlin.math.abs(ev.y - touchDownY)
                    if (dy > dx && dy > 24f) {
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP -> {
                    val dx = ev.x - touchDownX
                    val dy = ev.y - touchDownY
                    if (kotlin.math.abs(dx) > 55f && kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                        val dir = if (dx < 0f) 1 else -1
                        pickAndShowRandomHeroTrack(animateDirection = dir)
                        startHeroAutoSlideTimer()
                    } else if (kotlin.math.abs(dx) < 18f && kotlin.math.abs(dy) < 18f) {
                        v.performClick()
                    }
                    true
                }
                else -> false
            }
        }

        binding.cardHomeHeroMix.setOnClickListener { openHero() }
        binding.btnHeroMixPlay.setOnClickListener {
            heroCollection?.let { playHeroCollection(it, shuffle = false); return@setOnClickListener }
            val featured = currentHeroTrack ?: allTracks.randomOrNull()
            if (featured != null) {
                val others = allTracks.filter { it.id != featured.id }.shuffled()
                val queue = ArrayList<AudioTrack>(others.size + 1).apply {
                    add(featured)
                    addAll(others)
                }
                AudioPlayerController.setPlaylist(queue, 0, autoPlay = true, groupName = tr("Campuran", "Mezcla"))
            } else {
                Toast.makeText(this, tr("Pindai folder musik terlebih dahulu di Pustaka", "Primero escanea una carpeta de música en Biblioteca"), Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnHeroMixShuffle.setOnClickListener {
            heroCollection?.let { playHeroCollection(it, shuffle = true); return@setOnClickListener }
            if (allTracks.isNotEmpty()) {
                pickAndShowRandomHeroTrack(animateDirection = 1, onlySong = true)
                val featured = currentHeroTrack ?: allTracks.first()
                val others = allTracks.filter { it.id != featured.id }.shuffled()
                val queue = ArrayList<AudioTrack>(others.size + 1).apply {
                    add(featured)
                    addAll(others)
                }
                AudioPlayerController.setPlaylist(queue, 0, autoPlay = true, groupName = tr("Campuran Acak", "Mezcla aleatoria"))
            } else {
                Toast.makeText(this, tr("Pindai folder musik terlebih dahulu di Pustaka", "Primero escanea una carpeta de música en Biblioteca"), Toast.LENGTH_SHORT).show()
            }
        }

        // Quick Access Cards & "Lihat semua" (Disukai, Terakhir, Album, Artis)
        binding.cardQuickDisukai.setOnClickListener {
            openDisukaiScreen()
        }
        binding.cardQuickHiRes.setOnClickListener { openHiResList(play = false) }
        binding.cardAutoMost.setOnClickListener {
            openAutoList("Más escuchadas", "Lo que más pones", "Aún no hay datos: una canción cuenta cuando la escuchas al menos 30 segundos") { AutoLists.mostPlayed(this, it) }
        }
        binding.cardListening.setOnClickListener { listeningLauncher.launch(Intent(this, ListeningActivity::class.java)) }
        binding.cardAutoMix.setOnClickListener {
            openAutoList("Mix del día", "Cambia cada día", "Primero escanea una carpeta de música en Biblioteca") { AutoLists.dailyMix(this, it) }
        }
        binding.cardAutoOld.setOnClickListener {
            openAutoList("Para redescubrir", "Sin escuchar hace ${AutoLists.FORGOTTEN_DAYS} días o más",
                "Aquí saldrán las canciones que lleves ${AutoLists.FORGOTTEN_DAYS} días sin escuchar") { AutoLists.forgotten(it) }
        }
        binding.btnQuickHiResPlay.setOnClickListener { openHiResList(play = true) }
        binding.btnQuickDisukaiPlay.setOnClickListener {
            lifecycleScope.launch(Dispatchers.IO) {
                val liked = HiresiaLibraryDatabase.getInstance(this@MainActivity).getLikedTracks()
                withContext(Dispatchers.Main) {
                    if (liked.isNotEmpty()) {
                        AudioPlayerController.setPlaylist(liked, 0, autoPlay = true, groupName = tr("Disukai", "Favoritas"))
                    } else {
                        openDisukaiScreen()
                    }
                }
            }
        }

        binding.cardQuickTerakhir.setOnClickListener {
            openTerakhirScreen()
        }

        binding.cardQuickAlbum.setOnClickListener {
            switchNavTab(MainNavTab.PUSTAKA)
            selectLibraryTab(LibraryTab.ALBUM)
        }

        binding.cardQuickArtis.setOnClickListener {
            switchNavTab(MainNavTab.PUSTAKA)
            selectLibraryTab(LibraryTab.ARTIS)
        }

        // Playlist Buttons (Page 1 & Page 3 in PDF)
        binding.btnHomeNewPlaylist.setOnClickListener {
            openNewPlaylistScreen()
        }
        binding.layoutPlaylistEmpty.setOnClickListener {
            openNewPlaylistScreen()
        }
        binding.btnTambahPlaylistEmpty.setOnClickListener {
            openNewPlaylistScreen()
        }
        binding.btnTambahPlaylistGrid.setOnClickListener {
            openNewPlaylistScreen()
        }

        // Disukai screen buttons (Page 5 in PDF)
        binding.btnBackDisukai.setOnClickListener {
            closeDisukaiScreen()
        }
        binding.btnDisukaiPlay.setOnClickListener {
            val list = likedAdapter.getTracks()
            if (list.isNotEmpty()) {
                AudioPlayerController.setPlaylist(list, 0, groupName = tr("Disukai", "Favoritas"))
            } else {
                Toast.makeText(this, tr("Belum ada lagu disukai", "Aún no hay favoritas"), Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnDisukaiAddQueue.setOnClickListener {
            val list = likedAdapter.getTracks()
            if (list.isNotEmpty()) {
                QueueManager.addCustomTracks(list)
                Toast.makeText(this, tr("${list.size} lagu ditambahkan ke antrean", "${list.size} canciones agregadas a la cola"), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, tr("Belum ada lagu disukai", "Aún no hay favoritas"), Toast.LENGTH_SHORT).show()
            }
        }

        // Terakhir screen buttons (Page 6 in PDF)
        binding.btnBackTerakhir.setOnClickListener {
            closeTerakhirScreen()
        }
        binding.btnClearTerakhirHistory.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(tr("Hapus Riwayat Putar?", "¿Borrar el historial?"))
                .setMessage(tr("Daftar lagu yang terakhir diputar akan dibersihkan.", "Se borrará el historial de canciones recientes."))
                .setPositiveButton(tr("Hapus", "Borrar")) { _, _ ->
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                        db.clearRecentlyPlayedHistory()
                        withContext(Dispatchers.Main) {
                            loadRecentlyPlayedTracks()
                            Toast.makeText(this@MainActivity, tr("Riwayat berhasil dihapus", "Historial borrado"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                .setNegativeButton(tr("Cancelar", "Cancelar"), null)
                .show()
        }

        // Playlist Baru screen buttons (Page 3 in PDF)
        binding.btnBackNewPlaylist.setOnClickListener {
            closeNewPlaylistScreen()
        }
        binding.rowSelectTracksNewPlaylist.setOnClickListener {
            showSelectTracksDialog { selected ->
                selectedNewPlaylistTracks.clear()
                selectedNewPlaylistTracks.addAll(selected)
                binding.tvNewPlaylistTracksSubtitle.text = tr("${selected.size} lagu dipilih", "${selected.size} canciones seleccionadas")
            }
        }
        binding.btnCreatePlaylistConfirm.setOnClickListener {
            val name = binding.etNewPlaylistName.text.toString().trim()
            if (name.isEmpty()) {
                Toast.makeText(this, tr("Nama playlist tidak boleh kosong", "La lista necesita un nombre"), Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            lifecycleScope.launch(Dispatchers.IO) {
                val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                val plId = db.createPlaylist(name)
                for (trItem in selectedNewPlaylistTracks) {
                    db.addTrackToPlaylist(plId, trItem.id)
                }
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, tr("Playlist '$name' berhasil dibuat", "Lista '$name' creada"), Toast.LENGTH_SHORT).show()
                    closeNewPlaylistScreen()
                    loadPlaylists()
                }
            }
        }

        // Playlist Detail Screen Controls
        binding.btnBackPlaylistDetail.setOnClickListener {
            closePlaylistDetail()
        }

        binding.btnPlaylistDetailMenu.setOnClickListener {
            val pl = currentOpenedPlaylist
            if (pl != null) showPlaylistOptionsMenu(pl) else if (currentCollectionKind.isNotEmpty()) showCollectionMenu()
        }

        binding.cardPlaylistDetailCover.setOnClickListener {
            pickPlaylistCoverLauncher.launch("image/*")
        }

        binding.tvPlaylistDetailTitle.setOnClickListener {
            currentOpenedPlaylist?.let { pl -> showEditPlaylistNameDialog(pl) }
        }

        binding.btnPlaylistPlay.setOnClickListener {
            playCurrentPlaylist(shuffle = false)
        }

        binding.btnPlaylistShuffle.setOnClickListener {
            playCurrentPlaylist(shuffle = true)
        }

        binding.btnPlaylistAddTracks.setOnClickListener {
            currentOpenedPlaylist?.let { pl -> showAddTracksToPlaylistDialog(pl) }
        }
    }

    /* -------------------------------------------------------------
     * Library Screen (Page 2) Filters & Tabs
     * ------------------------------------------------------------- */
    private fun setupLibraryTabs() {
        binding.btnLibrarySettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        binding.btnTambahFolderPill.setOnClickListener {
            openAudioFolderLauncher.launch(null)
        }

        binding.chipTabLagu.setOnClickListener { selectLibraryTab(LibraryTab.LAGU) }
        binding.chipTabAlbum.setOnClickListener { selectLibraryTab(LibraryTab.ALBUM) }
        binding.chipTabArtis.setOnClickListener { selectLibraryTab(LibraryTab.ARTIS) }
        binding.chipTabFolder.setOnClickListener { selectLibraryTab(LibraryTab.FOLDER) }
    }

    private fun selectLibraryTab(tab: LibraryTab) {
        currentLibraryTab = tab
        binding.etLibrarySearch.hint = when (tab) {
            LibraryTab.LAGU -> "Buscar título, artista o álbum"
            LibraryTab.ALBUM -> "Buscar álbum o artista"
            LibraryTab.ARTIS -> "Buscar artista"
            LibraryTab.FOLDER -> "Buscar en esta carpeta"
        }
        val scheme = AudioSettingsRepository.getCurrentScheme()

        val pillLime = ContextCompat.getDrawable(this, R.drawable.bg_pill_lime)
        val pillDark = ContextCompat.getDrawable(this, R.drawable.bg_pill_dark)
        val selBg = ColorStateList.valueOf(scheme.accent)
        val unselBg = ColorStateList.valueOf(scheme.surface2)
        val selText = scheme.onAccent
        val unselText = scheme.text

        binding.chipTabLagu.background = if (tab == LibraryTab.LAGU) pillLime else pillDark
        binding.chipTabLagu.backgroundTintList = if (tab == LibraryTab.LAGU) selBg else unselBg
        binding.chipTabLagu.setTextColor(if (tab == LibraryTab.LAGU) selText else unselText)

        binding.chipTabAlbum.background = if (tab == LibraryTab.ALBUM) pillLime else pillDark
        binding.chipTabAlbum.backgroundTintList = if (tab == LibraryTab.ALBUM) selBg else unselBg
        binding.chipTabAlbum.setTextColor(if (tab == LibraryTab.ALBUM) selText else unselText)

        binding.chipTabArtis.background = if (tab == LibraryTab.ARTIS) pillLime else pillDark
        binding.chipTabArtis.backgroundTintList = if (tab == LibraryTab.ARTIS) selBg else unselBg
        binding.chipTabArtis.setTextColor(if (tab == LibraryTab.ARTIS) selText else unselText)

        binding.chipTabFolder.background = if (tab == LibraryTab.FOLDER) pillLime else pillDark
        binding.chipTabFolder.backgroundTintList = if (tab == LibraryTab.FOLDER) selBg else unselBg
        binding.chipTabFolder.setTextColor(if (tab == LibraryTab.FOLDER) selText else unselText)

        binding.layoutFolderNavHeader.visibility = if (tab == LibraryTab.FOLDER && currentFolderPath != "ROOT" && currentFolderPath.isNotEmpty()) View.VISIBLE else View.GONE

        refreshLibraryView()
    }

    /* Diapasón: búsqueda sin importar mayúsculas ni acentos ("beyonce" encuentra "Beyoncé"). */
    private val foldCache = HashMap<String, String>()
    private fun fold(s: String): String = foldCache.getOrPut(s) {
        java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.replace('’', '\'')
    }

    /** Todas las palabras escritas deben aparecer, en cualquier orden y en cualquiera de los textos. */
    private fun matches(q: String, vararg texts: String): Boolean =
        q.isEmpty() || fold(q).split(' ').all { w -> texts.any { fold(it).contains(w) } }

    private fun libraryQuery() = binding.etLibrarySearch.text?.toString()?.trim() ?: ""

    private fun filterTracks(q: String) = if (q.isEmpty()) allTracks else allTracks.filter { matches(q, it.title, it.artist, it.album) }

    private fun refreshLibraryView() {
        updateQuickCardCounts()
        when (currentLibraryTab) {
            LibraryTab.LAGU -> {
                if (binding.rvTracks.adapter !== trackAdapter) {
                    binding.rvTracks.layoutManager = LinearLayoutManager(this)
                    binding.rvTracks.adapter = trackAdapter
                }
                trackAdapter.updateTracks(filterTracks(libraryQuery()))
            }
            LibraryTab.ALBUM -> {
                if (binding.rvTracks.adapter !== albumAdapter) {
                    binding.rvTracks.layoutManager = GridLayoutManager(this, 2)
                    binding.rvTracks.adapter = albumAdapter
                }
                val q = libraryQuery()
                val albums = MediaRepository.getAlbums(allTracks).filter { matches(q, it.title, it.artist) }
                albumAdapter.updateAlbums(albums)
            }
            LibraryTab.ARTIS -> {
                if (binding.rvTracks.adapter !== artistAdapter) {
                    binding.rvTracks.layoutManager = LinearLayoutManager(this)
                    binding.rvTracks.adapter = artistAdapter
                }
                val q = libraryQuery()
                val artists = MediaRepository.getArtists(allTracks).filter { matches(q, it.name) }
                artistAdapter.updateArtists(artists)
            }
            LibraryTab.FOLDER -> {
                if (binding.rvTracks.adapter !== folderAdapter) {
                    binding.rvTracks.layoutManager = LinearLayoutManager(this)
                    binding.rvTracks.adapter = folderAdapter
                }
                loadFolderItems()
            }
        }
    }

    /* -------------------------------------------------------------
     * Adapters Setup
     * ------------------------------------------------------------- */
    private fun setupAdapters() {
        trackAdapter = TrackAdapter(
            tracks = emptyList(),
            onTrackClick = { index, track ->
                val allList = if (allTracks.isNotEmpty()) allTracks else trackAdapter.getTracks()
                val remaining = allList.filter { it.id != track.id }.shuffled()
                val randomizedQueue = ArrayList<AudioTrack>(remaining.size + 1).apply {
                    add(track)
                    addAll(remaining)
                }
                AudioPlayerController.setPlaylist(randomizedQueue, 0, autoPlay = true, groupName = "Pustaka")
                trackAdapter.setSelectedTrackId(track.id)
            },
            onTrackLongClick = { index, track ->
                showTrackOptionsDialog(index, track)
                true
            }
        )
        binding.rvTracks.setHasFixedSize(true)
        binding.rvTracks.itemAnimator = null
        binding.rvTracks.setItemViewCacheSize(24)

        searchAdapter = TrackAdapter(
            tracks = emptyList(),
            onTrackClick = { index, track ->
                val allList = if (allTracks.isNotEmpty()) allTracks else searchAdapter.getTracks()
                val remaining = allList.filter { it.id != track.id }.shuffled()
                val randomizedQueue = ArrayList<AudioTrack>(remaining.size + 1).apply {
                    add(track)
                    addAll(remaining)
                }
                AudioPlayerController.setPlaylist(randomizedQueue, 0, autoPlay = true, groupName = "Pencarian")
                searchAdapter.setSelectedTrackId(track.id)
            },
            onTrackLongClick = { index, track ->
                showTrackOptionsDialog(index, track)
                true
            }
        )
        binding.rvSearchResults.layoutManager = LinearLayoutManager(this)
        binding.rvSearchResults.setHasFixedSize(true)
        binding.rvSearchResults.itemAnimator = null
        binding.rvSearchResults.setItemViewCacheSize(20)
        binding.rvSearchResults.adapter = searchAdapter

        liveLyricsAdapter = LiveLyricsAdapter { lyric ->
            AudioPlayerController.seekTo((lyric.timeMs - lyricOffsetMs).coerceAtLeast(0L))
        }
        binding.rvLiveLyrics.layoutManager = LinearLayoutManager(this)
        binding.rvLiveLyrics.adapter = liveLyricsAdapter

        // Diapasón: tocar un álbum o artista solo lo abre; no reproduce ni cambia la cola.
        albumAdapter = AlbumAdapter(emptyList()) { album ->
            val albumTracks = MediaRepository.sortForAlbum(allTracks.filter { it.album.equals(album.title, ignoreCase = true) })
            openCollectionDetail(
                title = album.title,
                subtitlePrefix = album.artist.ifBlank { tr("Album", "Álbum") },
                coverUri = album.albumArtUri,
                tracks = albumTracks,
                kind = "album",
                fromLibrary = true
            )
        }

        artistAdapter = ArtistAdapter(emptyList()) { artist ->
            val artistTracks = MediaRepository.sortForArtist(allTracks.filter { MediaRepository.trackHasArtist(it, artist.name) })
            val dispName = if (artist.name.equals("Unknown Artist", true)) tr("Tidak diketahui", "Desconocido") else artist.name
            openCollectionDetail(
                title = dispName,
                subtitlePrefix = AppLanguageManager.formatAlbumsCount(artist.albumCount),
                coverUri = artist.albumArtUri,
                tracks = artistTracks,
                kind = "artist",
                artistKey = artist.name,
                fromLibrary = true
            )
        }

        folderAdapter = FolderAdapter(
            items = emptyList(),
            onItemClick = { item ->
                if (item.isDirectory) {
                    navigateIntoFolder(item.path)
                } else if (item.audioTrack != null) {
                    val folderTracks = folderAdapter.getItems().mapNotNull { it.audioTrack }
                    val idx = folderTracks.indexOfFirst { it.path == item.audioTrack.path }
                    if (idx != -1 && folderTracks.isNotEmpty()) {
                        AudioPlayerController.setPlaylist(folderTracks, idx)
                    } else {
                        val allIdx = allTracks.indexOfFirst { it.path == item.audioTrack.path }
                        AudioPlayerController.setPlaylist(allTracks, if (allIdx != -1) allIdx else 0)
                    }
                }
            },
            onActionClick = { item ->
                showFolderItemOptionsMenu(item)
            },
            onItemLongClick = { item ->
                showFolderItemOptionsMenu(item)
                true
            }
        )

        playlistAdapter = PlaylistAdapter(
            playlists = emptyList(),
            onPlaylistClick = { playlist ->
                openPlaylistDetail(playlist)
            },
            onPlaylistLongClick = { playlist ->
                showPlaylistOptionsMenu(playlist)
                true
            }
        )
        binding.rvPlaylists.layoutManager = GridLayoutManager(this, 2)
        binding.rvPlaylists.adapter = playlistAdapter

        playlistTrackAdapter = TrackAdapter(
            tracks = emptyList(),
            onTrackClick = { index, track ->
                val list = playlistTrackAdapter.getTracks()
                val plName = currentOpenedPlaylist?.name ?: currentOpenedCollectionTitle ?: "Playlist"
                val plId = currentOpenedPlaylist?.id
                AudioPlayerController.setPlaylist(list, index, groupName = plName, playlistId = plId, kind = collectionKindLabel())
                playlistTrackAdapter.setSelectedTrackId(track.id)
            },
            onTrackLongClick = { index, track ->
                if (currentOpenedPlaylist != null) {
                    showPlaylistTrackOptionsMenu(index, track)
                } else {
                    showTrackOptionsDialog(index, track)
                }
                true
            }
        )
        binding.rvPlaylistTracks.layoutManager = LinearLayoutManager(this)
        binding.rvPlaylistTracks.adapter = playlistTrackAdapter

        binding.rvTracks.layoutManager = LinearLayoutManager(this)
        binding.rvTracks.adapter = trackAdapter

        likedAdapter = LikedTrackAdapter(
            tracks = emptyList(),
            onTrackClick = { index, track ->
                val list = likedAdapter.getTracks()
                AudioPlayerController.setPlaylist(list, index, groupName = tr("Disukai", "Favoritas"))
            },
            onLikeClick = { track ->
                val newLiked = !track.isLiked
                lifecycleScope.launch(Dispatchers.IO) {
                    val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                    db.setTrackLiked(track.id, newLiked)
                    allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
                    val liked = db.getLikedTracks()
                    withContext(Dispatchers.Main) {
                        likedAdapter.updateTracks(liked)
                        binding.tvDisukaiCount.text = AppLanguageManager.formatSongsCount(liked.size)
                        binding.layoutDisukaiEmpty.visibility = if (liked.isEmpty()) View.VISIBLE else View.GONE
                        binding.rvDisukaiTracks.visibility = if (liked.isEmpty()) View.GONE else View.VISIBLE
                        refreshLibraryView()
                    }
                }
            },
            onTrackLongClick = { index, track ->
                showTrackOptionsDialog(index, track)
            }
        )
        binding.rvDisukaiTracks.layoutManager = LinearLayoutManager(this)
        binding.rvDisukaiTracks.adapter = likedAdapter

        recentTrackAdapter = RecentTrackAdapter(
            tracks = emptyList(),
            onTrackClick = { index, track ->
                val list = recentTrackAdapter.getTracks()
                AudioPlayerController.setPlaylist(list, index, groupName = tr("Terakhir", "Recientes"))
            },
            onTrackLongClick = { index, track ->
                showTrackOptionsDialog(index, track)
            }
        )
        binding.rvTerakhirTracks.layoutManager = LinearLayoutManager(this)
        binding.rvTerakhirTracks.adapter = recentTrackAdapter

        // Home Page 1 Horizontal Carousels (Terakhir diputar, Album, Artis)
        homeRecentCarouselAdapter = HomeRecentCarouselAdapter(emptyList()) { _, track ->
            val allList = if (allTracks.isNotEmpty()) allTracks else listOf(track)
            val remaining = allList.filter { it.id != track.id }
            val queue = ArrayList<AudioTrack>(remaining.size + 1).apply {
                add(track)
                addAll(remaining)
            }
            AudioPlayerController.setPlaylist(queue, 0, autoPlay = true, groupName = tr("Terakhir diputar", "Escuchadas recientemente"))
        }
        binding.rvHomeRecent.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvHomeRecent.adapter = homeRecentCarouselAdapter

        homeAlbumCarouselAdapter = HomeAlbumCarouselAdapter(emptyList()) { album ->
            val albumTracks = MediaRepository.sortForAlbum(allTracks.filter { it.album.equals(album.title, ignoreCase = true) })
            openCollectionDetail(
                title = album.title,
                subtitlePrefix = album.artist.ifBlank { tr("Album", "Álbum") },
                coverUri = album.albumArtUri,
                tracks = albumTracks,
                kind = "album"
            )
        }
        binding.rvHomeAlbums.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvHomeAlbums.adapter = homeAlbumCarouselAdapter

        homeArtistCarouselAdapter = HomeArtistCarouselAdapter(emptyList()) { artist ->
            val artistTracks = MediaRepository.sortForArtist(allTracks.filter { MediaRepository.trackHasArtist(it, artist.name) })
            val dispName = if (artist.name.equals("Unknown Artist", true)) tr("Tidak diketahui", "Desconocido") else artist.name
            openCollectionDetail(
                title = dispName,
                subtitlePrefix = AppLanguageManager.formatAlbumsCount(artist.albumCount),
                coverUri = artist.albumArtUri,
                tracks = artistTracks,
                kind = "artist",
                artistKey = artist.name
            )
        }
        binding.rvHomeArtists.layoutManager = LinearLayoutManager(this, LinearLayoutManager.HORIZONTAL, false)
        binding.rvHomeArtists.adapter = homeArtistCarouselAdapter
    }

    private fun startHeroAutoSlideTimer() {
        heroAutoSlideJob?.cancel()
        heroAutoSlideJob = lifecycleScope.launch {
            while (true) {
                kotlinx.coroutines.delay(7000L)
                if (currentNavTab == MainNavTab.BERANDA &&
                    binding.viewHome.visibility == View.VISIBLE &&
                    binding.layoutNowPlayingSheet.visibility != View.VISIBLE &&
                    allTracks.size > 1
                ) {
                    val randomDir = if ((0..1).random() == 0) 1 else -1
                    pickAndShowRandomHeroTrack(animateDirection = randomDir)
                }
            }
        }
    }

    private fun updateHomeGreeting() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val greeting = when (hour) {
            in 5..11 -> tr("Selamat pagi", "Buenos días")
            in 12..18 -> tr("Selamat siang", "Buenas tardes")
            else -> tr("Selamat malam", "Buenas noches")
        }
        binding.tvHomeGreeting.text = greeting
    }

    private fun pickAndShowRandomHeroTrack(animateDirection: Int = 1, onlySong: Boolean = false) {
        // Diapasón: 4 de cada 10 sugerencias son canciones; el resto, álbumes o artistas con 3 canciones o más
        heroCollection = if (onlySong || kotlin.random.Random.nextInt(10) < 4) null else randomHeroCollection()
        heroCollection?.let {
            bindHeroMixTrackUi(currentHeroTrack, animateDirection)
            improveHeroPhoto(it)
            return
        }
        if (allTracks.isEmpty()) {
            bindHeroMixTrackUi(null, animateDirection = 0)
            return
        }
        val candidates = if (allTracks.size > 1 && currentHeroTrack != null) {
            allTracks.filter { it.id != currentHeroTrack?.id }
        } else {
            allTracks
        }
        val chosen = candidates.randomOrNull() ?: allTracks.firstOrNull()
        currentHeroTrack = chosen
        bindHeroMixTrackUi(chosen, animateDirection)
        if (chosen != null && chosen.albumArtUri == null) {
            lifecycleScope.launch(Dispatchers.IO) {
                val hydrated = MediaRepository.ensureTrackArtwork(chosen)
                if (hydrated.albumArtUri != null) {
                    withContext(Dispatchers.Main) {
                        if (currentHeroTrack?.id == hydrated.id) {
                            currentHeroTrack = hydrated
                            bindHeroMixTrackUi(hydrated, animateDirection = 0)
                        }
                    }
                }
            }
        }
    }

    private fun bindHeroMixTrackUi(track: AudioTrack?, animateDirection: Int = 0) {
        val placeholderRes = AudioSettingsRepository.getDefaultCoverResId()
        val applyContent = {
            val h = heroCollection
            binding.tvHeroMixBadge.visibility = if (h != null || track != null) View.VISIBLE else View.GONE
            binding.tvHeroMixBadge.text = when (h?.kind) { "album" -> "ÁLBUM"; "artist" -> "ARTISTA"; else -> "CANCIÓN" }
            if (h != null) {
                binding.tvHeroMixTitle.text = h.title
                binding.tvHeroMixArtists.text = h.subtitle
                val c = h.cover
                var req = Glide.with(this).load(c ?: placeholderRes).centerCrop().placeholder(placeholderRes).error(placeholderRes)
                if (c is java.io.File) req = req.signature(com.bumptech.glide.signature.ObjectKey(c.lastModified()))
                req.into(binding.ivHeroMixBgCover)
            } else if (track != null) {
                binding.tvHeroMixTitle.text = track.title
                val artistClean = if (track.artist.equals("Unknown Artist", true) || track.artist.isBlank()) tr("Tidak diketahui", "Desconocido") else track.artist
                val albumClean = if (track.album.equals("Unknown Album", true) || track.album.isBlank()) "" else " · ${track.album}"
                binding.tvHeroMixArtists.text = "$artistClean$albumClean"

                if (track.albumArtUri != null) {
                    Glide.with(this)
                        .load(track.albumArtUri)
                        .centerCrop()
                        .placeholder(placeholderRes)
                        .error(placeholderRes)
                        .into(binding.ivHeroMixBgCover)
                } else {
                    Glide.with(this)
                        .load(placeholderRes)
                        .centerCrop()
                        .into(binding.ivHeroMixBgCover)
                }
            } else {
                binding.tvHeroMixTitle.text = tr("Belum Ada Lagu", "Aún no hay canciones")
                binding.tvHeroMixArtists.text = tr("Pindai folder musik di Pustaka untuk memulai", "Escanea una carpeta de música en Biblioteca para empezar")
                Glide.with(this)
                    .load(placeholderRes)
                    .centerCrop()
                    .into(binding.ivHeroMixBgCover)
            }
        }

        if (animateDirection != 0) {
            val slideDistance = 72f * resources.displayMetrics.density
            val slideOutX = if (animateDirection > 0) -slideDistance else slideDistance
            val slideInX = if (animateDirection > 0) slideDistance else -slideDistance
            binding.layoutHeroMixInner.animate().cancel()
            binding.layoutHeroMixInner.animate()
                .alpha(0.15f)
                .translationX(slideOutX)
                .setDuration(180)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction {
                    applyContent()
                    binding.layoutHeroMixInner.translationX = slideInX
                    binding.layoutHeroMixInner.animate()
                        .alpha(1f)
                        .translationX(0f)
                        .setDuration(240)
                        .setInterpolator(android.view.animation.DecelerateInterpolator())
                        .start()
                }
                .start()
        } else {
            applyContent()
        }
    }

    private fun refreshHomeCarousels() {
        updateHomeGreeting()
        lifecycleScope.launch(Dispatchers.IO) {
            if (allTracks.isNotEmpty() && allTracks.take(40).any { it.albumArtUri == null }) {
                allTracks = allTracks.mapIndexed { idx, tr ->
                    if (idx < 40 && tr.albumArtUri == null) MediaRepository.ensureTrackArtwork(tr) else tr
                }
            }
            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
            val rawRecents = db.getRecentlyPlayedTracks(500).ifEmpty { allTracks }
            val recents = rawRecents.mapIndexed { idx, tr ->
                if (idx < 30 && tr.albumArtUri == null) MediaRepository.ensureTrackArtwork(tr) else tr
            }
            val albums = MediaRepository.getAlbums(allTracks)
            val artists = MediaRepository.getArtists(allTracks)

            if (currentHeroTrack == null && allTracks.isNotEmpty()) {
                currentHeroTrack = MediaRepository.ensureTrackArtwork(allTracks.random())
            } else if (currentHeroTrack != null && currentHeroTrack?.albumArtUri == null) {
                currentHeroTrack = MediaRepository.ensureTrackArtwork(currentHeroTrack!!)
            }

            withContext(Dispatchers.Main) {
                // Si se borró u ocultó algo de lo sugerido, elegir otra cosa
                val ids = allTracks.mapTo(HashSet()) { it.id }
                val stale = heroCollection?.tracks?.any { it.id !in ids } ?: (currentHeroTrack?.let { it.id !in ids } ?: false)
                if (stale) { currentHeroTrack = null; pickAndShowRandomHeroTrack(animateDirection = 0) }
                else bindHeroMixTrackUi(currentHeroTrack, animateDirection = 0)
                homeRecentCarouselAdapter.updateTracks(recents)
                homeAlbumCarouselAdapter.updateAlbums(albums)
                homeArtistCarouselAdapter.updateArtists(artists)
            }
        }
    }

    /* -------------------------------------------------------------
     * Folder Hierarchy Browsing Controls (Single-Press Back Stack)
     * ------------------------------------------------------------- */
    private fun navigateIntoFolder(targetPath: String) {
        if (targetPath.isBlank() || targetPath == currentFolderPath) return
        folderBackStack.addLast(currentFolderPath)
        currentFolderPath = targetPath
        loadFolderItems()
    }

    private fun navigateFolderUp(): Boolean {
        if (currentFolderPath == "ROOT" || currentFolderPath.isEmpty()) {
            folderBackStack.clear()
            return false
        }
        currentFolderPath = if (folderBackStack.isNotEmpty()) {
            folderBackStack.removeLast()
        } else {
            "ROOT"
        }
        loadFolderItems()
        return true
    }

    private fun setupFolderControls() {
        val backAction: (View) -> Unit = {
            if (!navigateFolderUp()) {
                Toast.makeText(this, "Ya estás en la carpeta principal", Toast.LENGTH_SHORT).show()
            }
        }
        binding.btnFolderUp.setOnClickListener(backAction)
        binding.btnFolderBackRow.setOnClickListener(backAction)
    }

    private fun loadFolderItems() {
        val inSubfolder = (currentFolderPath != "ROOT" && currentFolderPath.isNotEmpty())
        binding.layoutFolderNavHeader.visibility = if (inSubfolder) View.VISIBLE else View.GONE
        binding.tvFolderCurrentName.text = if (inSubfolder) {
            File(currentFolderPath).name.ifBlank { currentFolderPath }
        } else ""
        lifecycleScope.launch(Dispatchers.IO) {
            val items = MediaRepository.getFolderItems(
                this@MainActivity,
                currentFolderPath,
                allTracks,
                currentFolderSortOrder
            )
            withContext(Dispatchers.Main) {
                val q = libraryQuery()
                folderAdapter.updateItems(items.filter { matches(q, it.name, it.audioTrack?.title ?: "", it.audioTrack?.artist ?: "") })
            }
        }
    }

    /* -------------------------------------------------------------
     * Queue (Antrean) Screen Interactions (Page 4, 5, 6 in PDF)
     * ------------------------------------------------------------- */
    private fun setupQueueInteractions() {
        queueGroupAdapter = QueueGroupAdapter(
            groups = emptyList(),
            onTrackClick = { group, trackIndex, track ->
                QueueManager.playTrackInGroup(group.id, trackIndex)
            },
            onRemoveTrack = { group, trackIndex, track ->
                QueueManager.removeTrack(group.id, trackIndex)
            },
            onGroupMenuClick = { group, anchor ->
                val popup = PopupMenu(this, anchor)
                val removeLabel = tr("Hapus grup", "Quitar grupo")
                popup.menu.add(removeLabel)
                popup.setOnMenuItemClickListener { item ->
                    if (item.title == removeLabel) {
                        QueueManager.removeGroup(group.id)
                        Toast.makeText(this, tr("Grup '${group.name}' dihapus dari antrean", "Grupo '${group.name}' quitado de la cola"), Toast.LENGTH_SHORT).show()
                        true
                    } else false
                }
                popup.show()
            },
            onAddSongToGroupClick = { group ->
                showSelectTracksDialog { selectedTracks ->
                    QueueManager.addCustomTracks(selectedTracks)
                    refreshQueueView()
                    Toast.makeText(this, tr("${selectedTracks.size} lagu ditambahkan ke antrean", "${selectedTracks.size} canciones agregadas a la cola"), Toast.LENGTH_SHORT).show()
                }
            },
            onToggleExpand = { group ->
                QueueManager.toggleGroupExpanded(group.id)
            }
        )

        binding.rvQueueGroups.layoutManager = LinearLayoutManager(this)
        binding.rvQueueGroups.itemAnimator = null
        binding.rvQueueGroups.setItemViewCacheSize(8)
        binding.rvQueueGroups.adapter = queueGroupAdapter
        queueGroupAdapter.attachToRecyclerView(binding.rvQueueGroups, binding.scrollQueueContent)

        binding.btnBackQueue.setOnClickListener {
            switchNavTab(MainNavTab.BERANDA)
        }

        binding.btnClearAllQueue.setOnClickListener {
            if (QueueManager.groups.value.isEmpty()) {
                Toast.makeText(this, "La cola ya está vacía", Toast.LENGTH_SHORT).show()
            } else {
                QueueManager.clearQueue()
                Toast.makeText(this, "Cola vaciada", Toast.LENGTH_SHORT).show()
            }
        }

        binding.btnBottomAddQueue.setOnClickListener {
            showAddQueueBottomSheet()
        }

        binding.cardNowPlayingQueue.setOnClickListener {
            showNowPlayingSheet()
        }

        // Live observation of queue groups and playing track
        lifecycleScope.launch {
            QueueManager.groups.collect { gs ->
                val total = gs.sumOf { it.tracks.size }
                binding.tvNowPlayingQueueSub.text = if (total == 1) "1 canción" else "$total canciones"
                if (currentNavTab == MainNavTab.ANTREAN && !queueGroupAdapter.isDragging) {
                    refreshQueueView()
                }
            }
        }
        lifecycleScope.launch {
            QueueManager.currentTrack.collect {
                if (currentNavTab == MainNavTab.ANTREAN && !queueGroupAdapter.isDragging) {
                    refreshQueueView()
                }
            }
        }
    }

    private var lastQueueNowPlayingTrackId: Long = -1L
    private var lastQueueNowPlayingOrigin: String = ""

    private fun refreshQueueView() {
        val groups = QueueManager.groups.value
        val currentTrack = QueueManager.currentTrack.value ?: AudioPlayerController.playbackState.value.currentTrack

        val isEmpty = groups.isEmpty() && currentTrack == null

        if (isEmpty) {
            lastQueueNowPlayingTrackId = -1L
            binding.layoutQueueEmpty.visibility = View.VISIBLE
            binding.scrollQueueContent.visibility = View.GONE
        } else {
            binding.layoutQueueEmpty.visibility = View.GONE
            binding.scrollQueueContent.visibility = View.VISIBLE

            // Current playing card (only rebind cover & marquee when track or origin actually changes)
            if (currentTrack != null) {
                binding.tvHeaderNowPlayingQueue.visibility = View.VISIBLE
                binding.cardNowPlayingQueue.visibility = View.VISIBLE
                if (lastQueueNowPlayingTrackId != currentTrack.id || lastQueueNowPlayingOrigin != currentTrack.originGroupName) {
                    lastQueueNowPlayingTrackId = currentTrack.id
                    lastQueueNowPlayingOrigin = currentTrack.originGroupName
                    binding.tvQueueNowPlayingTitle.text = currentTrack.title
                    binding.tvQueueNowPlayingTitle.restartMarquee()
                    val originStr = if (currentTrack.originGroupName.isNotEmpty()) {
                        val dispOrigin = AppLanguageManager.translateString(currentTrack.originGroupName)
                        tr(" · dari $dispOrigin", " · de $dispOrigin")
                    } else ""
                    binding.tvQueueNowPlayingSubtitle.text = "${currentTrack.artist}$originStr"

                    val placeholder = AudioSettingsRepository.getDefaultCoverResId()
                    if (currentTrack.albumArtUri != null) {
                        Glide.with(this)
                            .load(currentTrack.albumArtUri)
                            .override(128, 128)
                            .dontAnimate()
                            .placeholder(placeholder)
                            .error(placeholder)
                            .into(binding.ivQueueNowPlayingThumb)
                    } else {
                        binding.ivQueueNowPlayingThumb.setImageResource(placeholder)
                    }
                }
            } else {
                lastQueueNowPlayingTrackId = -1L
                binding.tvHeaderNowPlayingQueue.visibility = View.GONE
                binding.cardNowPlayingQueue.visibility = View.GONE
            }

            // Next section and groups
            binding.tvHeaderNextQueue.visibility = if (groups.isNotEmpty()) View.VISIBLE else View.GONE
            if (binding.rvQueueGroups.childCount == 0 && groups.isNotEmpty()) {
                binding.rvQueueGroups.post {
                    if (!queueGroupAdapter.isDragging) {
                        queueGroupAdapter.updateGroups(QueueManager.groups.value)
                    }
                }
            } else {
                queueGroupAdapter.updateGroups(groups)
            }
        }
    }

    private fun showAddQueueBottomSheet() {
        val dialog = BottomSheetDialog(this, R.style.Theme_Hiresia)
        val sheetBinding = BottomSheetAddQueueBinding.inflate(layoutInflater)
        dialog.setContentView(sheetBinding.root)

        val scheme = AudioSettingsRepository.getCurrentScheme()
        val cslAccent = ColorStateList.valueOf(scheme.accent)
        val cslOnAccent = ColorStateList.valueOf(scheme.onAccent)

        sheetBinding.root.backgroundTintList = ColorStateList.valueOf(scheme.surface)
        sheetBinding.tvSheetTitle.setTextColor(scheme.text)
        sheetBinding.tvLabelAddSongs.setTextColor(scheme.text)
        sheetBinding.tvLabelAddPlaylist.setTextColor(scheme.text)
        sheetBinding.tvSubAddSongs.setTextColor(scheme.muted)
        sheetBinding.tvSubAddPlaylist.setTextColor(scheme.muted)
        sheetBinding.viewDividerAddQueue.setBackgroundColor(scheme.line)

        // Circle background matches active palette (Aegean Blue #1664B0 on Aegean)
        sheetBinding.layoutIconAddSongs.backgroundTintList = cslAccent
        sheetBinding.layoutIconAddPlaylist.backgroundTintList = cslAccent

        // Logo lambang di menu tambah antrean: HARUS TERANG (scheme.onAccent #F6F7E8)
        sheetBinding.ivIconAddSongs.imageTintList = cslOnAccent
        sheetBinding.ivIconAddPlaylist.imageTintList = cslOnAccent

        sheetBinding.btnOptionAddSongs.setOnClickListener {
            dialog.dismiss()
            showSelectTracksDialog { selectedTracks ->
                QueueManager.addCustomTracks(selectedTracks)
                refreshQueueView()
                binding.scrollQueueContent.post {
                    binding.scrollQueueContent.fullScroll(View.FOCUS_DOWN)
                }
                Toast.makeText(this, tr("${selectedTracks.size} lagu ditambahkan ke antrean", "${selectedTracks.size} canciones agregadas a la cola"), Toast.LENGTH_SHORT).show()
            }
        }

        sheetBinding.btnOptionAddPlaylist.setOnClickListener {
            dialog.dismiss()
            showSelectPlaylistDialog { playlist, tracks ->
                QueueManager.addPlaylistGroup(playlist.name, tracks, playlist.id)
                refreshQueueView()
                binding.scrollQueueContent.post {
                    binding.scrollQueueContent.fullScroll(View.FOCUS_DOWN)
                }
                Toast.makeText(this, tr("Playlist '${playlist.name}' ditambahkan ke antrean", "Lista '${playlist.name}' agregada a la cola"), Toast.LENGTH_SHORT).show()
            }
        }

        AppLanguageManager.applyLanguageToViewTree(sheetBinding.root)
        dialog.show()
    }

    private fun showSelectTracksDialog(onSelected: (List<AudioTrack>) -> Unit) {
        if (allTracks.isEmpty()) {
            Toast.makeText(this, tr("Tidak ada lagu di pustaka", "No hay canciones en la biblioteca"), Toast.LENGTH_SHORT).show()
            return
        }

        val titles = allTracks.map { "${it.title} - ${it.artist}" }.toTypedArray()
        val checkedItems = BooleanArray(titles.size) { false }

        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Pilih Lagu untuk Antrean", "Elegir canciones para la cola"))
            .setMultiChoiceItems(titles, checkedItems) { _, which, isChecked ->
                checkedItems[which] = isChecked
            }
            .setPositiveButton(tr("Tambahkan", "Agregar")) { _, _ ->
                val chosen = allTracks.filterIndexed { idx, _ -> checkedItems[idx] }
                if (chosen.isNotEmpty()) {
                    onSelected(chosen)
                }
            }
            .setNegativeButton(tr("Cancelar", "Cancelar"), null)
            .show()
    }

    private fun showSelectPlaylistDialog(onSelected: (UserPlaylist, List<AudioTrack>) -> Unit) {
        val db = HiresiaLibraryDatabase.getInstance(this)
        val playlists = db.getAllPlaylists()
        if (playlists.isEmpty()) {
            Toast.makeText(this, tr("Belum ada playlist yang dibuat", "Aún no has creado listas"), Toast.LENGTH_SHORT).show()
            return
        }

        val names = playlists.map { "${it.name} (${AppLanguageManager.formatSongsCount(it.trackCount)})" }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Pilih Grup Playlist", "Elegir lista"))
            .setItems(names) { _, which ->
                val chosenPlaylist = playlists[which]
                val tracks = db.getPlaylistTracks(chosenPlaylist.id)
                if (tracks.isEmpty()) {
                    Toast.makeText(this, tr("Playlist '${chosenPlaylist.name}' masih kosong", "La lista '${chosenPlaylist.name}' está vacía"), Toast.LENGTH_SHORT).show()
                } else {
                    onSelected(chosenPlaylist, tracks)
                }
            }
            .setNegativeButton(tr("Cancelar", "Cancelar"), null)
            .show()
    }

    /* -------------------------------------------------------------
     * Real-Time Search (Page 2 & Page 3)
     * ------------------------------------------------------------- */
    private fun setupSearch() {
        // Library Search Box
        binding.etLibrarySearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim() ?: ""
                binding.btnClearLibrarySearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                refreshLibraryView() // Diapasón: busca en la pestaña que esté abierta
                binding.rvTracks.scrollToPosition(0)
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        })

        binding.btnClearLibrarySearch.setOnClickListener {
            binding.etLibrarySearch.setText("")
        }

        // Global Search Tab Box
        binding.etGlobalSearch.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString()?.trim() ?: ""
                binding.btnClearGlobalSearch.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                if (q.isNotEmpty()) {
                    // Diapasón: sobre la biblioteca ya cargada, para que cuente con los datos corregidos
                    searchAdapter.updateTracks(filterTracks(q))
                } else {
                    searchAdapter.updateTracks(emptyList())
                }
            }
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        })

        binding.btnClearGlobalSearch.setOnClickListener {
            binding.etGlobalSearch.setText("")
        }
    }

    private fun syncSystemBarColors() {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        val topIdleBar = if (AudioSettingsRepository.isObsidianGold) {
            android.graphics.Color.parseColor("#2A2F34")
        } else {
            scheme.page
        }
        if (::binding.isInitialized && binding.layoutNowPlayingSheet.visibility == View.VISIBLE) {
            window.statusBarColor = nowPlayingTopBarColor ?: topIdleBar
            window.navigationBarColor = nowPlayingBottomBarColor ?: scheme.page
        } else {
            window.statusBarColor = topIdleBar
            window.navigationBarColor = scheme.page
        }
    }

    private fun applyNowPlayingBackdrop(bitmap: Bitmap?) {
        lifecycleScope.launch {
            AlbumArtBlurHelper.applyBlurredBackground(
                this@MainActivity,
                bitmap,
                binding.ivNowPlayingBlurredBg,
                binding.viewNowPlayingGradientOverlay
            ) { topColor, bottomColor ->
                nowPlayingTopBarColor = topColor
                nowPlayingBottomBarColor = bottomColor
                syncSystemBarColors()
            }
        }
    }

    private fun showNowPlayingSheet() {
        val sheet = binding.layoutNowPlayingSheet
        if (sheet.visibility == View.VISIBLE) return
        currentLyricsTrackId = null // Diapasón: ahora sí puede buscar la letra en Internet
        val curState = AudioPlayerController.playbackState.value
        binding.sbNowPlaying.max = curState.totalDurationMs.toInt()
        binding.sbNowPlaying.progress = curState.currentPositionMs.toInt()
        binding.tvNowPlayingPosition.text = formatDuration(curState.currentPositionMs)
        sheet.animate().cancel()
        val h = if (sheet.height > 0) sheet.height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
        sheet.translationY = h
        sheet.alpha = 1f
        sheet.visibility = View.VISIBLE
        syncSystemBarColors()
        sheet.animate()
            .translationY(0f)
            .setDuration(260)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.5f))
            .start()
        binding.tvNowPlayingTitle.restartMarquee()
    }

    private fun hideNowPlayingSheet() {
        val sheet = binding.layoutNowPlayingSheet
        if (sheet.visibility != View.VISIBLE) return
        sheet.animate().cancel()
        val h = if (sheet.height > 0) sheet.height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
        val pageBg = AudioSettingsRepository.getCurrentScheme().page
        window.statusBarColor = pageBg
        window.navigationBarColor = pageBg
        sheet.animate()
            .translationY(h)
            .setDuration(220)
            .setInterpolator(android.view.animation.AccelerateInterpolator(1.5f))
            .withEndAction {
                sheet.visibility = View.GONE
                sheet.translationY = 0f
                syncSystemBarColors()
            }
            .start()
    }

    /* -------------------------------------------------------------
     * Floating Mini Player (Connected to Now Playing Screen)
     * ------------------------------------------------------------- */
    private fun setupMiniPlayer() {
        binding.layoutMiniPlayer.setOnClickListener {
            showNowPlayingSheet()
        }

        binding.layoutMiniBadge.setOnClickListener {
            AudioOutputBottomSheet.show(this)
        }

        binding.btnMiniPlayPause.setOnClickListener {
            AudioPlayerController.togglePlayPause()
            val isPlaying = AudioPlayerController.playbackState.value.isPlaying
            binding.btnMiniPlayPause.setImageResource(
                if (isPlaying) R.drawable.ic_pause_black else R.drawable.ic_play_black
            )
        }
    }

    /* -------------------------------------------------------------
     * Now Playing Screen (Page 3)
     * ------------------------------------------------------------- */
    private fun setupNowPlayingSheet() {
        binding.btnCollapseNowPlaying.setOnClickListener {
            hideNowPlayingSheet()
        }

        // Tapping the Audio Stream Telemetry Pill opens the Realtime Audio Output Pipeline Inspector
        binding.layoutAudioTelemetryPill.setOnClickListener {
            AudioOutputBottomSheet.show(this)
        }
        binding.tvAudioSourceInfo.setOnClickListener {
            AudioOutputBottomSheet.show(this)
        }
        binding.layoutBitPerfectBadge.setOnClickListener {
            AudioOutputBottomSheet.show(this)
        }
        binding.tvAudioOutputInfo.setOnClickListener {
            AudioOutputBottomSheet.show(this)
        }

        binding.layoutNowPlayingLyricLine.setOnClickListener {
            openKaraoke()
        }

        binding.ivNowPlayingCover.setOnClickListener {
            binding.layoutLiveLyricsContainer.visibility = View.VISIBLE
            // Al abrir la letra se vuelve a pedir; ahora sí puede descargarla si no está guardada.
            currentLyricsTrackId = null
            val lyrics = liveLyricsAdapter.getLyrics()
            val pos = AudioPlayerController.playbackState.value.currentPositionMs + lyricOffsetMs
            val activeIdx = lyrics.indexOfLast { it.timeMs <= pos }
            if (activeIdx >= 0) {
                liveLyricsAdapter.setActiveIndex(activeIdx)
                binding.rvLiveLyrics.post {
                    val layoutMgr = binding.rvLiveLyrics.layoutManager as? LinearLayoutManager
                    val rvH = binding.rvLiveLyrics.height
                    val offset = if (rvH > 0) (rvH / 2) - 40 else 80
                    layoutMgr?.scrollToPositionWithOffset(activeIdx, offset)
                }
            }
        }

        binding.btnHeaderLyricsClose.setOnClickListener {
            binding.layoutLiveLyricsContainer.visibility = View.GONE
        }

        binding.btnNowPlayingPlayPause.setOnClickListener {
            AudioPlayerController.togglePlayPause()
            val isPlaying = AudioPlayerController.playbackState.value.isPlaying
            binding.btnNowPlayingPlayPause.setImageResource(
                if (isPlaying) R.drawable.ic_pause_black else R.drawable.ic_play_black
            )
        }

        binding.btnNowPlayingPrev.setOnClickListener {
            AudioPlayerController.previous()
        }

        binding.btnNowPlayingNext.setOnClickListener {
            AudioPlayerController.next()
        }

        binding.btnNowPlayingHeart.setOnClickListener {
            val cur = AudioPlayerController.playbackState.value.currentTrack ?: return@setOnClickListener
            val newLiked = !cur.isLiked
            cur.isLiked = newLiked
            lifecycleScope.launch(Dispatchers.IO) {
                val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                db.setTrackLiked(cur.id, newLiked)
                AudioPlayerController.saveSessionAndWidget()
                allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
                withContext(Dispatchers.Main) {
                    binding.btnNowPlayingHeart.setImageResource(
                        if (newLiked) R.drawable.ic_card_heart else R.drawable.ic_heart_outline
                    )
                    refreshLibraryView()
                    val msg = if (newLiked) "Agregada a Favoritas" else "Quitada de Favoritas"
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }

        binding.btnNowPlayingMenu.setOnClickListener {
            showNowPlayingOptionsMenu()
        }

        binding.btnNowPlayingShuffle.setOnClickListener {
            val on = AudioPlayerController.toggleShuffle()
            QueueManager.resetShuffleHistory()
            updateNowPlayingShuffleUi(on)
            Toast.makeText(this, if (on) "Aleatorio activado" else "Aleatorio desactivado", Toast.LENGTH_SHORT).show()
        }

        // Diapasón: la portada se ajusta para que todo quepa sin desplazarse.
        binding.svNowPlaying.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) binding.svNowPlaying.post { fitNowPlayingCover() }
        }
        binding.cardNowPlayingCover.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) binding.cardNowPlayingCover.post { updateAuraGeometry() }
        }

        binding.btnNowPlayingRepeat.setOnClickListener {
            val newMode = AudioPlayerController.cycleRepeatMode()
            updateNowPlayingRepeatUi(newMode)
        }

        binding.btnNowPlayingQueue.setOnClickListener {
            hideNowPlayingSheet()
            switchNavTab(MainNavTab.ANTREAN)
        }

        binding.sbNowPlaying.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val mx = seekBar?.max ?: 0
                binding.waveNowPlaying.setProgressFraction(if (mx > 0) progress.toFloat() / mx else 0f)
                if (fromUser) {
                    binding.tvNowPlayingPosition.text = formatDuration(progress.toLong())
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {
                isUserTrackingSeekBar = true
            }
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                isUserTrackingSeekBar = false
                seekBar?.let { AudioPlayerController.seekTo(it.progress.toLong()) }
            }
        })

        // DAC Volume quick pill
        binding.btnNowPlayingVolumeRow.setOnClickListener {
            audiophileVolumeController.showDialog(autoDismiss = false)
        }

        // Equalizer shortcut
        binding.btnNowPlayingEq.setOnClickListener {
            startActivity(Intent(this, EqualizerActivity::class.java))
        }
    }

    private val audiophileVolumeController by lazy {
        AudiophileVolumeController(this) {
            binding.tvNowPlayingVolumeLabel.text = compactVolumeLabel(AudioPlayerController.getNowPlayingVolumeLabel())
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (AudioSettingsRepository.isBlockUsbHidEnabled && UsbAudioDeviceManager.connectedDac.value != null) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_HEADSETHOOK,
                KeyEvent.KEYCODE_ASSIST,
                KeyEvent.KEYCODE_VOICE_ASSIST,
                KeyEvent.KEYCODE_SEARCH -> return true
            }
        }
        if (audiophileVolumeController.handleDispatchKeyEvent(event)) {
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (audiophileVolumeController.handleKeyDown(keyCode)) {
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (audiophileVolumeController.handleKeyUp(keyCode)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /* -------------------------------------------------------------
     * Reactive StateFlow Observers
     * ------------------------------------------------------------- */
    private fun observePlaybackState() {
        lifecycleScope.launch {
            AudioPlayerController.playbackState.collectLatest { state ->
                updatePlaybackUi(state)
            }
        }
        lifecycleScope.launch {
            AudioPlayerController.volumeFraction.collectLatest {
                binding.tvNowPlayingVolumeLabel.text = compactVolumeLabel(AudioPlayerController.getNowPlayingVolumeLabel())
            }
        }
        lifecycleScope.launch {
            AudioPlayerController.routeNoticeEvent.collect { rawNotice ->
                Toast.makeText(
                    this@MainActivity,
                    AppLanguageManager.translateString(rawNotice),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun updatePlaybackUi(state: PlaybackState) {
        val track = state.currentTrack
        if (track == null) {
            displayedTrackId = -1L
            displayedLiked = null
            displayedIsPlaying = null
            displayedRepeatMode = null
            displayedShuffle = null
            displayedOutputDevice = null
            displayedBitPerfect = null
            binding.layoutMiniPlayer.visibility = View.GONE
            return
        }

        // 1. Static Metadata Update (ONLY WHEN TRACK CHANGES - NEVER RESET TEXT WHILE PLAYING!)
        if (displayedTrackId != track.id) {
            displayedTrackId = track.id

            // Mini Player Track info
            if (binding.tvMiniTrackTitle.text.toString() != track.title) {
                binding.tvMiniTrackTitle.text = track.title
            }
            binding.tvMiniTrackTitle.restartMarquee()
            binding.tvMiniTrackArtist.text = track.artist
            binding.layoutMiniBadge.visibility = View.GONE

            val miniPlaceholder = AudioSettingsRepository.getDefaultCoverResId()
            if (track.albumArtUri != null) {
                Glide.with(this).load(track.albumArtUri)
                    .placeholder(miniPlaceholder)
                    .error(miniPlaceholder)
                    .into(binding.ivMiniCoverArt)
            } else {
                Glide.with(this).clear(binding.ivMiniCoverArt)
                binding.ivMiniCoverArt.setImageResource(miniPlaceholder)
            }

            // Now Playing Sheet Track info
            if (binding.tvNowPlayingTitle.text.toString() != track.title) {
                binding.tvNowPlayingTitle.text = track.title
            }
            binding.tvNowPlayingTitle.restartMarquee()
            if (artistLineTrackId != track.id || artistLineAlbum != track.album) {
                artistLineTrackId = track.id
                artistLineAlbum = track.album
                bindArtistAlbumLine(track)
            }
            val isHiRes = track.isDsd || track.bitDepth > 16 || track.sampleRate > 48000
            val hiResVis = if (isHiRes) View.VISIBLE else View.GONE
            if (binding.tvHiResBadge.visibility != hiResVis) binding.tvHiResBadge.visibility = hiResVis
            binding.tvNowPlayingDuration.text = formatDuration(state.totalDurationMs)

            binding.tvNowPlayingSubHeader.text = tr("Sedang diputar dari", "Reproduciendo desde")
            val rawOrigin = if (track.originGroupName.isNotBlank()) track.originGroupName else (currentOpenedPlaylist?.name ?: tr("Pustaka", "Biblioteca"))
            binding.tvNowPlayingPlaylistOrigin.text = AppLanguageManager.translateString(rawOrigin)
            binding.tvAudioSourceInfo.text = track.technicalFormatString

            val coverPlaceholder = AudioSettingsRepository.getDefaultCoverResId()
            if (track.albumArtUri != null) {
                Glide.with(this)
                    .asBitmap()
                    .load(track.albumArtUri)
                    .placeholder(coverPlaceholder)
                    .error(coverPlaceholder)
                    .into(object : CustomTarget<Bitmap>() {
                        override fun onResourceReady(
                            resource: Bitmap,
                            transition: Transition<in Bitmap>?
                        ) {
                            binding.ivNowPlayingCover.setImageBitmap(resource)
                            applyNowPlayingBackdrop(resource)
                            extractCoverAccent(resource)
                            coverEnterAnimation()
                        }

                        override fun onLoadCleared(placeholder: Drawable?) {
                            binding.ivNowPlayingCover.setImageDrawable(placeholder)
                        }

                        override fun onLoadFailed(errorDrawable: Drawable?) {
                            binding.ivNowPlayingCover.setImageResource(coverPlaceholder)
                            applyNowPlayingBackdrop(null)
                            extractCoverAccent(null)
                            coverEnterAnimation()
                        }
                    })
            } else {
                Glide.with(this).clear(binding.ivNowPlayingCover)
                binding.ivNowPlayingCover.setImageResource(coverPlaceholder)
                applyNowPlayingBackdrop(null)
                extractCoverAccent(null)
                coverEnterAnimation()
            }

            // Force sync of icons on track change
            displayedLiked = null
            displayedIsPlaying = null
            displayedPositionSec = -1L
            binding.tvNowPlayingVolumeLabel.text = compactVolumeLabel(AudioPlayerController.getNowPlayingVolumeLabel())
            refreshHomeCarousels()
        }

        // Visibility of Mini Player
        if (currentNavTab != MainNavTab.ANTREAN) {
            if (binding.layoutMiniPlayer.visibility != View.VISIBLE) {
                binding.layoutMiniPlayer.visibility = View.VISIBLE
            }
        } else {
            if (binding.layoutMiniPlayer.visibility != View.GONE) {
                binding.layoutMiniPlayer.visibility = View.GONE
            }
        }

        // 2. Play/Pause State (ONLY WHEN PLAYING STATE CHANGES)
        if (displayedIsPlaying != state.isPlaying) {
            displayedIsPlaying = state.isPlaying
            val playPauseIcon = if (state.isPlaying) R.drawable.ic_pause_black else R.drawable.ic_play_black
            binding.btnMiniPlayPause.setImageResource(playPauseIcon)
            binding.btnNowPlayingPlayPause.setImageResource(playPauseIcon)
            if (state.isPlaying) {
                binding.tvNowPlayingTitle.restartMarquee()
                binding.tvMiniTrackTitle.restartMarquee()
            }
        }

        // 3. Liked Status (ONLY WHEN LIKED CHANGES)
        if (displayedLiked != track.isLiked) {
            displayedLiked = track.isLiked
            binding.btnNowPlayingHeart.setImageResource(
                if (track.isLiked) R.drawable.ic_card_heart else R.drawable.ic_heart_outline
            )
        }

        // 4. Repeat Mode (ONLY WHEN REPEAT MODE CHANGES)
        if (displayedShuffle != state.isShuffle) {
            displayedShuffle = state.isShuffle
            updateNowPlayingShuffleUi(state.isShuffle)
        }
        if (displayedRepeatMode != state.repeatMode) {
            displayedRepeatMode = state.repeatMode
            updateNowPlayingRepeatUi(state.repeatMode)
        }

        // 5. Output Device & Bit-Perfect Badge (ONLY WHEN CHANGED)
        val dspNow = AudioPlayerController.activeDspLabel()
        if (displayedOutputDevice != state.outputDeviceName || displayedBitPerfect != state.isBitPerfect || displayedDsp != dspNow) {
            displayedOutputDevice = state.outputDeviceName
            displayedBitPerfect = state.isBitPerfect
            displayedDsp = dspNow
            binding.tvAudioOutputInfo.text = "Salida: ${state.outputDeviceName}"
            val bitPerfectLabel = when {
                state.isBitPerfect && dspNow != null -> "$dspNow activo"
                state.isBitPerfect -> "✓ Bit-perfect"
                state.isHiResDriver -> "✓ Hi-Res directo"
                state.isUsbExclusive -> "✓ USB directo"
                else -> "Mixer"
            }
            binding.tvBitPerfectStatus.text = bitPerfectLabel
            binding.tvBitPerfectStatus.setTextColor(ContextCompat.getColor(this, R.color.on_accent))
            binding.ivBitPerfectIcon.setColorFilter(ContextCompat.getColor(this, R.color.on_accent))
        }

        // 6. SeekBar & Position Tick (throttled text update 1x/sec; skip hidden sheet work)
        val sheetVisible = binding.layoutNowPlayingSheet.visibility == View.VISIBLE
        if (!isUserTrackingSeekBar) {
            if (sheetVisible) {
                val maxDur = state.totalDurationMs.toInt()
                if (binding.sbNowPlaying.max != maxDur) {
                    binding.sbNowPlaying.max = maxDur
                }
                binding.sbNowPlaying.progress = state.currentPositionMs.toInt()
            }
            val posSec = state.currentPositionMs / 1000L
            if (displayedPositionSec != posSec) {
                displayedPositionSec = posSec
                binding.tvNowPlayingPosition.text = formatDuration(state.currentPositionMs)
            }
        }

        // 7. Spotify Live Lyrics Syncing
        if (waveTrackId != track.id) {
            waveTrackId = track.id
            val cachedWave = WaveformCache.cached(this, track)
            binding.waveNowPlaying.setLevels(cachedWave)
            if (cachedWave == null) {
                val t = track
                lifecycleScope.launch(Dispatchers.Default) {
                    val lv = WaveformCache.compute(this@MainActivity, t)
                    withContext(Dispatchers.Main) { if (waveTrackId == t.id) binding.waveNowPlaying.setLevels(lv) }
                }
            }
        }
        if (currentLyricsTrackId != track.id) {
            currentLyricsTrackId = track.id
            lyricOffsetMs = getLyricOffset(track)
            // Diapasón: solo se usa Internet con la pantalla de reproducción abierta.
            val lyricsAllowed = sheetVisible
            val immediateLyrics = LiveLyricsManager.loadLyrics(this@MainActivity, track, lyricsAllowed) { loadedTrackId, newLyrics ->
                runOnUiThread {
                    if (lyricsResultToastPending && loadedTrackId == track.id) {
                        lyricsResultToastPending = false
                        val msg = when {
                            newLyrics.any { it.synced } -> "Letra sincronizada encontrada"
                            LiveLyricsManager.lastNetworkFailed -> "No se pudo conectar con LRCLIB; revisa tu conexión"
                            newLyrics.size > 1 -> "Solo se encontró letra sin tiempos"
                            else -> "No se encontró letra para esta canción"
                        }
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                    }
                    if (currentLyricsTrackId == loadedTrackId) {
                        liveLyricsAdapter.setLyrics(newLyrics)
                        val curPos = AudioPlayerController.playbackState.value.currentPositionMs
                        val active = newLyrics.indexOfLast { it.timeMs <= curPos + lyricOffsetMs }
                        if (active >= 0) {
                            liveLyricsAdapter.setActiveIndex(active)
                            val layoutMgr = binding.rvLiveLyrics.layoutManager as? LinearLayoutManager
                            val rvH = binding.rvLiveLyrics.height
                            val offset = if (rvH > 0) (rvH / 2) - 40 else 80
                            layoutMgr?.scrollToPositionWithOffset(active, offset)
                        }
                    }
                }
            }
            liveLyricsAdapter.setLyrics(immediateLyrics)
        }
        if (sheetVisible) {
            updateLiveLyricLine(state.currentPositionMs, state.totalDurationMs)
            updateCoverGlow(state.vuLeft, state.vuRight)
        }
        if (sheetVisible && binding.layoutLiveLyricsContainer.visibility == View.VISIBLE) {
            val lyrics = liveLyricsAdapter.getLyrics()
            if (lyrics.isNotEmpty()) {
                val activeIdx = lyrics.indexOfLast { it.timeMs <= state.currentPositionMs + lyricOffsetMs }
                if (activeIdx >= 0 && liveLyricsAdapter.setActiveIndex(activeIdx)) {
                    val layoutMgr = binding.rvLiveLyrics.layoutManager as? LinearLayoutManager
                    val rvH = binding.rvLiveLyrics.height
                    val offset = if (rvH > 0) (rvH / 2) - 40 else 80
                    layoutMgr?.scrollToPositionWithOffset(activeIdx, offset)
                }
            }
        }
    }

    /** Diapasón: corrige título, artista y álbum (se guarda en la app; el archivo no se modifica). */
    private fun showCorrectTagsDialog(track: AudioTrack) {
        val d = resources.displayMetrics.density
        val pad = (20 * d).toInt()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * d).toInt(), pad, 0)
        }
        fun field(hint: String, value: String): EditText = EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine(true)
            box.addView(TextView(this@MainActivity).apply {
                text = hint
                textSize = 12f
                setPadding(0, (10 * d).toInt(), 0, 0)
            })
            box.addView(this)
        }
        val etTitle = field("Título", track.title)
        val etArtist = field("Artista (varios: separa con ;)", track.artist)
        val etAlbum = field("Álbum", track.album)
        val hasOverride = TagOverrides.get(this, track) != null
        if (hasOverride) {
            box.addView(TextView(this).apply {
                text = "Esta canción ya tiene correcciones guardadas."
                textSize = 12f
                setPadding(0, (12 * d).toInt(), 0, 0)
            })
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("Corregir datos")
            .setView(box)
            .setPositiveButton("Guardar", null)
            .setNeutralButton("Buscar en MusicBrainz", null)
            .setNegativeButton(if (hasOverride) "Restaurar original" else "Cancelar", null)
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val t = etTitle.text.toString().trim()
                val a = etArtist.text.toString().trim()
                val al = etAlbum.text.toString().trim()
                if (t.isEmpty()) { etTitle.error = "Escribe un título"; return@setOnClickListener }
                val prev = TagOverrides.get(this, track) ?: TagOverrides.Override(null, null, null)
                TagOverrides.set(this, track, prev.copy(title = t, artist = a.ifBlank { null }, album = al.ifBlank { null }))
                dialog.dismiss()
                reloadLibraryAfterCorrection("Datos guardados")
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
                if (hasOverride) {
                    TagOverrides.set(this, track, null)
                    reloadLibraryAfterCorrection("Se restauraron los datos del archivo")
                }
                dialog.dismiss()
            }
            dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                Toast.makeText(this, "Buscando en MusicBrainz…", Toast.LENGTH_SHORT).show()
                lifecycleScope.launch {
                    val results = MusicBrainz.searchRecordings(etTitle.text.toString().trim(), etArtist.text.toString().trim())
                    if (results.isEmpty()) {
                        val msg = if (MusicBrainz.lastNetworkFailed) MusicBrainz.failureMessage()
                                  else "MusicBrainz no encontró esa canción; prueba con otro título o artista"
                        Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                        return@launch
                    }
                    Toast.makeText(this@MainActivity, "Se encontraron ${results.size} resultados", Toast.LENGTH_SHORT).show()
                    val labels = results.map { r ->
                        r.title + " — " + r.artist + (if (r.album.isNotBlank()) "\n" + r.album else "") + (if (r.year.isNotBlank()) " (" + r.year + ")" else "")
                    }.toTypedArray()
                    MaterialAlertDialogBuilder(this@MainActivity)
                        .setTitle("Resultados de MusicBrainz")
                        .setItems(labels) { _, i ->
                            val r = results[i]
                            etTitle.setText(r.title)
                            etArtist.setText(r.artist)
                            if (r.album.isNotBlank()) etAlbum.setText(r.album)
                            Toast.makeText(this@MainActivity, "Datos copiados; toca Guardar para aplicarlos", Toast.LENGTH_SHORT).show()
                        }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            }
        }
        dialog.show()
    }

    private fun reloadLibraryAfterCorrection(msg: String) {
        lifecycleScope.launch(Dispatchers.IO) {
            allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
            withContext(Dispatchers.Main) {
                displayedTrackId = -1L // que la pantalla de reproducción vuelva a escribir los datos
                AudioPlayerController.refreshTags(allTracks)
                refreshLibraryView()
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun compactVolumeLabel(raw: String): String {
        if (raw.startsWith("Vol. DAC: ")) {
            // "Vol. DAC: -16.7 dB (74%)" -> "-16.7 dB"
            return raw.removePrefix("Vol. DAC: ").substringBefore(" (")
        }
        // "Vol: 0% (Bit-Perfect)" -> "0%" (la insignia de arriba ya dice Bit-perfect)
        return raw.removePrefix("Vol: ").removePrefix("DAC: ").removeSuffix(" (Bit-Perfect)")
    }

    /* ---------------- Diapasón: letra en vivo, colores de la portada y brillo ---------------- */
    private var currentCoverAccent: Int? = null
    private var coverAccentAnimator: android.animation.ValueAnimator? = null
    private var glowLevel = 0f

    private val auraDrawable by lazy {
        android.graphics.drawable.GradientDrawable().apply {
            gradientType = android.graphics.drawable.GradientDrawable.RADIAL_GRADIENT
        }
    }

    /** Centra el aura en la portada y le da un radio que cubre casi toda la pantalla. */
    private fun updateAuraGeometry() {
        val aura = binding.viewNowPlayingAura
        val card = binding.cardNowPlayingCover
        if (aura.width <= 0 || card.width <= 0) return
        val a = IntArray(2); val c = IntArray(2)
        aura.getLocationInWindow(a); card.getLocationInWindow(c)
        val cx = (c[0] - a[0] + card.width / 2f) - aura.translationX
        val cy = (c[1] - a[1] + card.height / 2f) - aura.translationY
        auraDrawable.setGradientCenter(cx / aura.width, cy / aura.height)
        auraDrawable.gradientRadius = maxOf(aura.width, aura.height) * 0.6f
        aura.pivotX = cx; aura.pivotY = cy
        aura.background = auraDrawable
    }

    private fun reduceMotion(): Boolean = try {
        android.provider.Settings.Global.getFloat(contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    } catch (_: Exception) { false }

    private fun npAccent(): Int = currentCoverAccent ?: AudioSettingsRepository.getCurrentScheme().accent

    private fun onAccentFor(color: Int): Int =
        if (androidx.core.graphics.ColorUtils.calculateLuminance(color) > 0.45) android.graphics.Color.parseColor("#0B1A2B")
        else android.graphics.Color.WHITE

    private fun updateLiveLyricLine(rawPos: Long, total: Long) {
        val pos = rawPos + lyricOffsetMs
        val card = binding.layoutNowPlayingLyricLine
        val lyrics = liveLyricsAdapter.getLyrics()
        val usable = lyrics.isNotEmpty() && lyrics.all { it.synced } &&
            !(lyrics.size == 1 && lyrics[0].text.startsWith("♫"))
        val vis = if (usable) View.VISIBLE else View.GONE
        if (card.visibility != vis) {
            card.visibility = vis
            binding.svNowPlaying.post { fitNowPlayingCover() }
        }
        if (!usable) return
        val idx = lyrics.indexOfLast { it.timeMs <= pos }
        if (idx < 0) {
            binding.klNowPlayingLyric.setLine(lyrics[0].text)
            binding.klNowPlayingLyric.setHighlight(0f)
            binding.tvNowPlayingNextLyric.text = lyrics.getOrNull(1)?.text ?: ""
            return
        }
        val line = lyrics[idx]
        val next = lyrics.getOrNull(idx + 1)
        binding.klNowPlayingLyric.setLine(line.text)
        val nextText = next?.text ?: ""
        if (binding.tvNowPlayingNextLyric.text.toString() != nextText) binding.tvNowPlayingNextLyric.text = nextText
        val nextT = next?.timeMs ?: if (total > 0) total else line.timeMs + 5000L
        val len = line.text.length
        val chars = if (line.words.isNotEmpty()) {
            val wIdx = line.words.indexOfLast { it.timeMs <= pos }
            if (wIdx < 0) 0f else {
                val w = line.words[wIdx]
                val wNext = line.words.getOrNull(wIdx + 1)
                val endChar = wNext?.charStart ?: len
                val endT = wNext?.timeMs ?: minOf(nextT, w.timeMs + 900L)
                val frac = if (endT > w.timeMs) ((pos - w.timeMs).toFloat() / (endT - w.timeMs)).coerceIn(0f, 1f) else 1f
                w.charStart + (endChar - w.charStart) * frac
            }
        } else {
            // Barrido estimado: no dura más que la separación con la siguiente línea
            val span = minOf(nextT - line.timeMs, len * 95L + 700L).coerceAtLeast(400L)
            ((pos - line.timeMs).toFloat() / span).coerceIn(0f, 1f) * len
        }
        binding.klNowPlayingLyric.setHighlight(chars)
    }

    private fun updateCoverGlow(vuL: Float, vuR: Float) {
        // Diapasón: aura de color detrás de todo el contenido, centrada en la portada
        val aura = binding.viewNowPlayingAura
        if (reduceMotion()) {
            aura.alpha = 0.55f; aura.scaleX = 1f; aura.scaleY = 1f
            return
        }
        val lvl = maxOf(vuL, vuR)
        val f = if (lvl <= 0.0001f) 0f else ((20f * kotlin.math.log10(lvl) + 30f) / 30f).coerceIn(0f, 1f)
        glowLevel = maxOf(f, glowLevel * 0.86f)
        aura.alpha = 0.35f + 0.6f * glowLevel
        val sc = 1f + 0.10f * glowLevel
        aura.scaleX = sc; aura.scaleY = sc
    }

    private fun coverEnterAnimation() {
        if (reduceMotion() || binding.layoutNowPlayingSheet.visibility != View.VISIBLE) return
        val card = binding.cardNowPlayingCover
        card.animate().cancel()
        card.alpha = 0.35f
        card.translationX = 28 * resources.displayMetrics.density
        card.animate().alpha(1f).translationX(0f).setDuration(320)
            .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    /** Toma el color principal de la portada y lo aclara para que se lea sobre el fondo oscuro. */
    private fun extractCoverAccent(bmp: Bitmap?) {
        if (bmp == null || !AudioSettingsRepository.isObsidianGold) { animateCoverAccent(null); return }
        try {
            androidx.palette.graphics.Palette.from(bmp).maximumColorCount(16).generate { p ->
                val sw = p?.vibrantSwatch ?: p?.lightVibrantSwatch ?: p?.mutedSwatch ?: p?.dominantSwatch
                val hsl = sw?.hsl?.copyOf()
                val color = if (hsl == null || hsl[1] < 0.18f) null else {
                    hsl[1] = hsl[1].coerceAtLeast(0.45f)
                    hsl[2] = hsl[2].coerceIn(0.62f, 0.78f)
                    androidx.core.graphics.ColorUtils.HSLToColor(hsl)
                }
                animateCoverAccent(color)
            }
        } catch (_: Exception) { animateCoverAccent(null) }
    }

    private fun animateCoverAccent(target: Int?) {
        val to = target ?: AudioSettingsRepository.getCurrentScheme().accent
        val from = currentCoverAccent ?: AudioSettingsRepository.getCurrentScheme().accent
        currentCoverAccent = to
        coverAccentAnimator?.cancel()
        if (from == to || reduceMotion()) { applyCoverAccentColors(to); return }
        coverAccentAnimator = android.animation.ValueAnimator.ofArgb(from, to).apply {
            duration = 450
            addUpdateListener { applyCoverAccentColors(it.animatedValue as Int) }
            start()
        }
    }

    private fun applyCoverAccentColors(c: Int) {
        val csl = ColorStateList.valueOf(c)
        val on = ColorStateList.valueOf(onAccentFor(c))
        binding.btnNowPlayingPlayPause.backgroundTintList = csl
        binding.btnNowPlayingPlayPause.imageTintList = on
        binding.sbNowPlaying.thumbTintList = csl
        binding.waveNowPlaying.setPlayedColor(c)
        binding.layoutBitPerfectBadge.backgroundTintList = csl
        binding.btnNowPlayingPrev.imageTintList = csl
        binding.btnNowPlayingNext.imageTintList = csl
        binding.ivNowPlayingEqIcon.imageTintList = csl
        binding.ivNowPlayingVolumeIcon.imageTintList = csl
        binding.ivNowPlayingQueueIcon.imageTintList = csl
        binding.tvHiResBadge.setTextColor(c)
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            binding.cardNowPlayingCover.outlineSpotShadowColor = c
            binding.cardNowPlayingCover.outlineAmbientShadowColor = c
        }
        binding.btnNowPlayingHeart.imageTintList = csl
        auraDrawable.colors = intArrayOf(
            androidx.core.graphics.ColorUtils.setAlphaComponent(c, 190),
            androidx.core.graphics.ColorUtils.setAlphaComponent(c, 80),
            androidx.core.graphics.ColorUtils.setAlphaComponent(c, 0)
        )
        if (binding.viewNowPlayingAura.background !== auraDrawable) binding.viewNowPlayingAura.background = auraDrawable
        binding.layoutNowPlayingLyricLine.backgroundTintList =
            ColorStateList.valueOf(androidx.core.graphics.ColorUtils.setAlphaComponent(c, 30))
        binding.klNowPlayingLyric.highlightColor = c
        val st = AudioPlayerController.playbackState.value
        updateNowPlayingShuffleUi(st.isShuffle)
        updateNowPlayingRepeatUi(st.repeatMode)
    }

    private fun observeUsbDac() {
        lifecycleScope.launch {
            UsbAudioDeviceManager.connectedDac.collectLatest { dac ->
                if (dac != null) {
                    Toast.makeText(this@MainActivity, "DAC USB conectado: ${dac.name}", Toast.LENGTH_SHORT).show()
                }
                AudioPlayerController.syncVolumeToNative()
                binding.tvNowPlayingVolumeLabel.text = compactVolumeLabel(AudioPlayerController.getNowPlayingVolumeLabel())
                val isUsb = (dac != null)
                binding.btnNowPlayingVolume.setColorFilter(
                    ContextCompat.getColor(this@MainActivity, if (isUsb) R.color.lime_primary else R.color.text_secondary)
                )
            }
        }
    }

    private fun observeVolume() {
        lifecycleScope.launch {
            AudioPlayerController.volumeFraction.collectLatest {
                binding.tvNowPlayingVolumeLabel.text = compactVolumeLabel(AudioPlayerController.getNowPlayingVolumeLabel())
            }
        }
    }

    /* -------------------------------------------------------------
     * Back Press Navigation
     * ------------------------------------------------------------- */
    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                // If now playing sheet is open, close it first
                if (binding.layoutNowPlayingSheet.visibility == View.VISIBLE) {
                    hideNowPlayingSheet()
                    return
                }

                // If new playlist screen is open, close it
                if (binding.viewNewPlaylist.visibility == View.VISIBLE) {
                    closeNewPlaylistScreen()
                    return
                }

                // If disukai screen is open, close it
                if (binding.viewDisukai.visibility == View.VISIBLE) {
                    closeDisukaiScreen()
                    return
                }

                // If terakhir screen is open, close it
                if (binding.viewTerakhir.visibility == View.VISIBLE) {
                    closeTerakhirScreen()
                    return
                }

                // If playlist detail is open, close it first
                if (binding.viewPlaylistDetail.visibility == View.VISIBLE) {
                    closePlaylistDetail()
                    return
                }

                // If inside a folder hierarchy, pop 1 visited folder level cleanly
                if (currentNavTab == MainNavTab.PUSTAKA && currentLibraryTab == LibraryTab.FOLDER && currentFolderPath != "ROOT") {
                    if (navigateFolderUp()) return
                }

                // If not on Home tab, return to Home tab
                if (currentNavTab != MainNavTab.BERANDA) {
                    switchNavTab(MainNavTab.BERANDA)
                    return
                }

                isEnabled = false
                onBackPressedDispatcher.onBackPressed()
            }
        })
    }

    /* -------------------------------------------------------------
     * Media Library Loader & Database Queries
     * ------------------------------------------------------------- */
    private fun checkPermissionsAndLoad() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.READ_MEDIA_AUDIO)
        } else {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        permissionLauncher.launch(permissions.toTypedArray())
    }

    private fun loadMediaLibrary() {
        lifecycleScope.launch(Dispatchers.IO) {
            allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
            // Diapasón: la primera vez, completar números de pista de la biblioteca existente
            if (MediaRepository.backfillTrackNumbers(this@MainActivity, allTracks) > 0) {
                allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
            }
            withContext(Dispatchers.Main) {
                val count = allTracks.size
                val totalMs = allTracks.sumOf { it.durationMs }
                val hours = totalMs / (1000 * 60 * 60)
                binding.tvLibraryStats.text = AppLanguageManager.formatSongsHours(count, hours)
                updateQuickCardCounts()

                loadPlaylists()
                refreshHomeCarousels()
                refreshLibraryView()

                // Diapasón: dejar lista, en pausa, la última canción y su cola
                if (AudioPlayerController.playbackState.value.currentTrack == null && intent?.data == null) {
                    AudioPlayerController.restoreSession()
                }
                if (openPlayerPending) {
                    openPlayerPending = false
                    if (AudioPlayerController.playbackState.value.currentTrack != null) binding.root.post { showNowPlayingSheet() }
                }
            }
        }
    }

    private fun importAudioFolder(treeUri: Uri) {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        val dlgBinding = DialogScanLoadingBinding.inflate(layoutInflater)
        dlgBinding.rootScanLoadingDialog.setBackgroundColor(scheme.surface)
        dlgBinding.tvScanLoadingTitle.setTextColor(scheme.text)
        dlgBinding.tvScanLoadingTitle.text = tr("Memindai Folder Musik...", "Escaneando carpeta de música...")
        dlgBinding.tvScanLoadingCount.setTextColor(scheme.accent)
        dlgBinding.tvScanLoadingCount.text = tr("0 lagu ditemukan", "0 canciones encontradas")
        dlgBinding.tvScanLoadingFile.setTextColor(scheme.muted)
        dlgBinding.tvScanLoadingFile.text = tr("Menyiapkan akses folder...", "Preparando acceso a la carpeta...")
        dlgBinding.pbScanSpinner.indeterminateTintList = ColorStateList.valueOf(scheme.accent)
        dlgBinding.pbScanBar.indeterminateTintList = ColorStateList.valueOf(scheme.accent)
        dlgBinding.btnCancelScanLoading.backgroundTintList = ColorStateList.valueOf(scheme.surface2)
        dlgBinding.btnCancelScanLoading.setTextColor(scheme.text)
        dlgBinding.btnCancelScanLoading.text = tr("Batalkan", "Cancelar")

        val dialog = MaterialAlertDialogBuilder(this)
            .setView(dlgBinding.root)
            .setCancelable(false)
            .create()

        dlgBinding.btnCancelScanLoading.setOnClickListener {
            MediaRepository.abortScan()
            dlgBinding.btnCancelScanLoading.isEnabled = false
            dlgBinding.tvScanLoadingFile.text = tr("Menghentikan pemindaian...", "Deteniendo escaneo...")
        }
        dialog.show()

        lifecycleScope.launch(Dispatchers.IO) {
            var lastUiUpdate = 0L
            var importedCount = 0
            try {
                val imported = MediaRepository.importFromTreeUri(this@MainActivity, treeUri) { folderName, curFile, count ->
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUiUpdate >= 80L) {
                        lastUiUpdate = now
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && dialog.isShowing) {
                                dlgBinding.tvScanLoadingTitle.text = tr("Memindai: $folderName", "Escaneando: $folderName")
                                dlgBinding.tvScanLoadingCount.text = tr("$count lagu ditemukan", "$count canciones encontradas")
                                dlgBinding.tvScanLoadingFile.text = curFile
                            }
                        }
                    }
                }
                importedCount = imported.size
                allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
            } finally {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        dialog.dismiss()
                    }
                    val msg = if (MediaRepository.isScanAborted) {
                        tr("Pemindaian folder dibatalkan", "Escaneo de carpeta cancelado")
                    } else {
                        tr("Berhasil memindai $importedCount lagu dari folder", "Se escanearon $importedCount canciones de la carpeta")
                    }
                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                    loadMediaLibrary()
                }
            }
        }
    }

    /* -------------------------------------------------------------
     * Playlist CRUD & Detail Operations (Page 1 & 2 & 3 in PDF)
     * ------------------------------------------------------------- */
    private fun loadPlaylists() {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
            val playlists = db.getAllPlaylists()
            withContext(Dispatchers.Main) {
                if (playlists.isEmpty()) {
                    binding.layoutPlaylistEmpty.visibility = View.VISIBLE
                    binding.layoutPlaylistContent.visibility = View.GONE
                } else {
                    binding.layoutPlaylistEmpty.visibility = View.GONE
                    binding.layoutPlaylistContent.visibility = View.VISIBLE
                    playlistAdapter.updatePlaylists(playlists)
                }

                currentOpenedPlaylist?.let { cur ->
                    val updated = playlists.find { it.id == cur.id }
                    if (updated != null) {
                        currentOpenedPlaylist = updated
                        refreshPlaylistDetailUi(updated)
                    }
                }
            }
        }
    }

    private fun showCreatePlaylistDialog(trackToAdd: AudioTrack? = null) {
        val input = EditText(this).apply {
            hint = "Nombre de la lista"
            setSingleLine()
            setPadding(48, 36, 48, 36)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Nueva lista")
            .setView(input)
            .setPositiveButton("Crear") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                        val id = db.createPlaylist(name)
                        if (trackToAdd != null) {
                            db.addTrackToPlaylist(id, trackToAdd.id)
                        }
                        val created = db.getPlaylistById(id)
                        withContext(Dispatchers.Main) {
                            Toast.makeText(this@MainActivity, "Lista '$name' creada", Toast.LENGTH_SHORT).show()
                            loadPlaylists()
                            if (created != null && trackToAdd == null) {
                                openPlaylistDetail(created)
                            }
                        }
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun openPlaylistDetail(playlist: UserPlaylist) {
        currentOpenedPlaylist = playlist
        currentOpenedCollectionTitle = null
        binding.btnPlaylistDetailMenu.visibility = View.VISIBLE
        binding.btnPlaylistAddTracks.visibility = View.VISIBLE
        binding.cardPlaylistDetailCover.isClickable = true
        binding.tvPlaylistDetailTitle.isClickable = true

        binding.viewHome.animate()
            .alpha(0f)
            .setDuration(120)
            .withEndAction {
                binding.viewHome.visibility = View.GONE
                binding.viewHome.alpha = 1f
                binding.viewPlaylistDetail.alpha = 0f
                binding.viewPlaylistDetail.translationY = 20f
                binding.viewPlaylistDetail.visibility = View.VISIBLE
                binding.viewPlaylistDetail.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(200)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
            .start()
        binding.viewQueue.visibility = View.GONE
        binding.viewSearch.visibility = View.GONE
        binding.viewLibrary.visibility = View.GONE
        refreshPlaylistDetailUi(playlist)
    }

    private fun openCollectionDetail(
        title: String,
        subtitlePrefix: String,
        coverUri: Uri?,
        tracks: List<AudioTrack>,
        kind: String = "",
        artistKey: String = "",
        fromLibrary: Boolean = false
    ) {
        currentOpenedPlaylist = null
        currentOpenedCollectionTitle = title
        currentCollectionKind = kind
        currentCollectionArtistKey = artistKey.ifBlank { title }
        currentCollectionTracks = tracks
        currentCollectionSubtitle = subtitlePrefix
        collectionFromLibrary = fromLibrary
        binding.btnPlaylistDetailMenu.visibility = if (kind.isNotEmpty()) View.VISIBLE else View.GONE
        binding.btnPlaylistAddTracks.visibility = View.GONE
        binding.cardPlaylistDetailCover.isClickable = false
        binding.tvPlaylistDetailTitle.isClickable = false

        binding.tvPlaylistDetailTitle.text = title
        val totalMinutes = tracks.sumOf { it.durationMs } / (1000 * 60)
        val prefixTranslated = AppLanguageManager.translateString(subtitlePrefix)
        binding.tvPlaylistDetailStats.text = "$prefixTranslated · ${AppLanguageManager.formatSongsMinutes(tracks.size, totalMinutes)}"

        val placeholder = AudioSettingsRepository.getDefaultCoverResId()
        val effectiveCover = coverUri ?: tracks.firstNotNullOfOrNull { it.albumArtUri }
        if (effectiveCover != null) {
            Glide.with(this)
                .load(effectiveCover)
                .placeholder(placeholder)
                .error(placeholder)
                .into(binding.ivPlaylistDetailCover)
        } else {
            Glide.with(this).clear(binding.ivPlaylistDetailCover)
            binding.ivPlaylistDetailCover.setImageResource(placeholder)
        }
        playlistTrackAdapter.updateTracks(tracks)
        if (kind == "artist") bindArtistHeader(currentCollectionArtistKey, effectiveCover)

        binding.viewHome.animate()
            .alpha(0f)
            .setDuration(120)
            .withEndAction {
                binding.viewHome.visibility = View.GONE
                binding.viewHome.alpha = 1f
                binding.viewPlaylistDetail.alpha = 0f
                binding.viewPlaylistDetail.translationY = 20f
                binding.viewPlaylistDetail.visibility = View.VISIBLE
                binding.viewPlaylistDetail.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(200)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
            .start()
        binding.viewQueue.visibility = View.GONE
        binding.viewSearch.visibility = View.GONE
        binding.viewLibrary.visibility = View.GONE
    }

    private fun closePlaylistDetail() {
        val back = if (collectionFromLibrary) binding.viewLibrary else binding.viewHome
        collectionFromLibrary = false
        currentCollectionKind = ""
        binding.viewPlaylistDetail.animate()
            .alpha(0f)
            .setDuration(120)
            .withEndAction {
                binding.viewPlaylistDetail.visibility = View.GONE
                binding.viewPlaylistDetail.alpha = 1f
                back.alpha = 0f
                back.translationY = 20f
                back.visibility = View.VISIBLE
                back.animate()
                    .alpha(1f)
                    .translationY(0f)
                    .setDuration(200)
                    .setInterpolator(android.view.animation.DecelerateInterpolator())
                    .start()
            }
            .start()
        currentOpenedPlaylist = null
        currentOpenedCollectionTitle = null
        loadPlaylists()
    }

    /* ---------- Diapasón: menú de álbum / artista ---------- */

    private fun collectionKindLabel(): String = when {
        currentOpenedPlaylist != null -> "Lista"
        currentCollectionKind == "album" -> "Álbum"
        currentCollectionKind == "artist" -> "Artista"
        currentCollectionKind == "lista" -> "Lista"
        else -> ""
    }

    private fun saveArtistPhoto(name: String, uri: Uri) {
        Toast.makeText(this, "Guardando foto…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                try {
                    // Glide corrige la orientación y reduce la imagen
                    val bmp = Glide.with(applicationContext).asBitmap().load(uri)
                        .diskCacheStrategy(com.bumptech.glide.load.engine.DiskCacheStrategy.NONE)
                        .override(800, 800).centerInside().submit().get()
                    val out = java.io.ByteArrayOutputStream()
                    bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, out)
                    MusicBrainz.saveCustomPhoto(this@MainActivity, name, out.toByteArray())
                    true
                } catch (e: Exception) { android.util.Log.w("MainActivity", "Foto de artista", e); false }
            }
            Toast.makeText(this@MainActivity, if (ok) "Foto guardada para $name" else "No se pudo leer esa imagen", Toast.LENGTH_LONG).show()
            if (!ok) return@launch
            if (currentCollectionKind == "artist" && currentCollectionArtistKey == name)
                bindArtistHeader(name, currentCollectionTracks.firstNotNullOfOrNull { it.albumArtUri })
            refreshHomeCarousels()
            refreshLibraryView()
        }
    }

    private fun showCollectionMenu() {
        val title = currentOpenedCollectionTitle ?: return
        val tracks = currentCollectionTracks
        val isAlbum = currentCollectionKind == "album"
        val opts = mutableListOf("Agregar a la cola", "Reproducir después")
        if (isAlbum) {
            opts += "Corregir todo el álbum"
            opts += "Buscar portada en MusicBrainz"
            opts += "Usar la misma portada en todo el álbum"
            if (AlbumCovers.has(this, title)) opts += "Quitar portada elegida"
        } else if (currentCollectionKind == "artist") {
            opts += "Elegir foto desde la galería"
            if (MusicBrainz.isCustomPhoto(this, currentCollectionArtistKey)) opts += "Quitar foto elegida"
            opts += "Buscar foto otra vez"
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(opts.toTypedArray()) { _, which ->
                when (opts[which]) {
                    "Agregar a la cola" -> {
                        AudioPlayerController.addCollectionToQueue(title, tracks, collectionKindLabel())
                        Toast.makeText(this, "Agregado a la cola: $title", Toast.LENGTH_SHORT).show()
                    }
                    "Reproducir después" -> {
                        AudioPlayerController.playCollectionNext(tracks)
                        Toast.makeText(this, "Sonará después: $title", Toast.LENGTH_SHORT).show()
                    }
                    "Corregir todo el álbum" -> albumFixLauncher.launch(
                        Intent(this, AlbumFixActivity::class.java)
                            .putExtra(AlbumFixActivity.EXTRA_ALBUM, title)
                            .putExtra(AlbumFixActivity.EXTRA_IDS, tracks.map { it.id }.toLongArray())
                    )
                    "Buscar portada en MusicBrainz" -> searchAlbumCover(title, tracks)
                    "Usar la misma portada en todo el álbum" -> useCommonAlbumCover(title, tracks)
                    "Quitar portada elegida" -> {
                        AlbumCovers.clear(this, title)
                        reloadCollectionAfterCoverChange("Se quitó la portada elegida")
                    }
                    "Elegir foto desde la galería" -> {
                        pendingPhotoArtist = currentCollectionArtistKey
                        try { pickArtistPhotoLauncher.launch("image/*") }
                        catch (_: Exception) { Toast.makeText(this, "No hay una app para elegir imágenes", Toast.LENGTH_LONG).show() }
                    }
                    "Quitar foto elegida" -> {
                        MusicBrainz.forgetPhoto(this, currentCollectionArtistKey)
                        Toast.makeText(this, "Se quitó la foto elegida", Toast.LENGTH_SHORT).show()
                        bindArtistHeader(currentCollectionArtistKey, tracks.firstNotNullOfOrNull { it.albumArtUri })
                        refreshHomeCarousels()
                        refreshLibraryView()
                    }
                    "Buscar foto otra vez" -> {
                        if (!AudioSettingsRepository.isArtistPhotosEnabled) {
                            Toast.makeText(this, "Activa \"Descargar fotos de artistas\" en Ajustes", Toast.LENGTH_LONG).show()
                        } else {
                            MusicBrainz.forgetPhoto(this, currentCollectionArtistKey)
                            Toast.makeText(this, "Buscando foto del artista…", Toast.LENGTH_SHORT).show()
                            bindArtistHeader(currentCollectionArtistKey, tracks.firstNotNullOfOrNull { it.albumArtUri }, notify = true)
                        }
                    }
                }
            }
            .show()
    }

    /** Cabecera del artista: su foto en círculo si existe, o la portada; con una etiqueta. */
    private fun bindArtistHeader(name: String, fallback: Uri?, notify: Boolean = false) {
        val placeholder = AudioSettingsRepository.getDefaultCoverResId()
        val baseStats = binding.tvPlaylistDetailStats.text.toString().substringBefore("\n")
        fun showPhoto(f: java.io.File) {
            if (currentCollectionArtistKey != name) return
            Glide.with(this).load(f).signature(com.bumptech.glide.signature.ObjectKey(f.lastModified())).placeholder(placeholder).transform(com.bumptech.glide.load.resource.bitmap.CircleCrop())
                .into(binding.ivPlaylistDetailCover)
            binding.tvPlaylistDetailStats.text = "$baseStats\nFoto: " + (if (MusicBrainz.isCustomPhoto(this, name)) "elegida por ti" else "Wikimedia Commons")
        }
        val cached = MusicBrainz.cachedPhoto(this, name)
        if (cached != null) { showPhoto(cached); return }
        if (fallback != null) Glide.with(this).load(fallback).placeholder(placeholder).into(binding.ivPlaylistDetailCover)
        if (!AudioSettingsRepository.isArtistPhotosEnabled) {
            binding.tvPlaylistDetailStats.text = "$baseStats\nSin foto (descarga de fotos apagada)"
            return
        }
        binding.tvPlaylistDetailStats.text = "$baseStats\nBuscando foto del artista…"
        lifecycleScope.launch {
            val f = MusicBrainz.fetchArtistPhoto(this@MainActivity, name)
            if (currentCollectionArtistKey != name) return@launch
            if (f != null) showPhoto(f)
            else binding.tvPlaylistDetailStats.text = "$baseStats\nSin foto del artista; se usa una portada"
            if (notify) {
                val msg = when {
                    f != null -> "Foto del artista encontrada"
                    MusicBrainz.lastNetworkFailed -> "No se pudo conectar; revisa tu conexión"
                    else -> "No se encontró foto de $name en Wikidata ni Wikipedia"
                }
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun searchAlbumCover(album: String, tracks: List<AudioTrack>) {
        val artist = tracks.groupingBy { it.artist.substringBefore(";").trim() }.eachCount().maxByOrNull { it.value }?.key ?: ""
        Toast.makeText(this, "Buscando portada de $album en MusicBrainz…", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val res = MusicBrainz.findAlbumCover(album, artist)
            if (res == null) {
                val msg = if (MusicBrainz.lastNetworkFailed) MusicBrainz.failureMessage()
                          else "No se encontró portada para \"$album\""
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                return@launch
            }
            Toast.makeText(this@MainActivity, "Portada encontrada; revisa y confirma", Toast.LENGTH_SHORT).show()
            val bmp = android.graphics.BitmapFactory.decodeByteArray(res.bytes, 0, res.bytes.size)
            val img = android.widget.ImageView(this@MainActivity).apply {
                adjustViewBounds = true
                scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                setImageBitmap(bmp)
                val pad = (16 * resources.displayMetrics.density).toInt()
                setPadding(pad, pad, pad, 0)
            }
            MaterialAlertDialogBuilder(this@MainActivity)
                .setTitle("${res.title}\n${res.artist}")
                .setView(img)
                .setPositiveButton("Usar en todo el álbum") { _, _ ->
                    AlbumCovers.save(this@MainActivity, album, res.bytes)
                    reloadCollectionAfterCoverChange("Portada aplicada a $album")
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }
    }

    private fun useCommonAlbumCover(album: String, tracks: List<AudioTrack>) {
        Toast.makeText(this, "Aplicando la portada más usada del álbum…", Toast.LENGTH_SHORT).show()
        val best = tracks.mapNotNull { it.albumArtUri }.groupingBy { it.toString() }.eachCount().maxByOrNull { it.value }?.key
        if (best == null) {
            Toast.makeText(this, "Ninguna canción del álbum tiene portada", Toast.LENGTH_LONG).show()
            return
        }
        lifecycleScope.launch(Dispatchers.IO) {
            val bytes = try { contentResolver.openInputStream(Uri.parse(best))?.use { it.readBytes() } } catch (e: Exception) { null }
            withContext(Dispatchers.Main) {
                if (bytes == null || bytes.isEmpty()) {
                    Toast.makeText(this@MainActivity, "No se pudo leer la portada", Toast.LENGTH_LONG).show()
                } else {
                    AlbumCovers.save(this@MainActivity, album, bytes)
                    reloadCollectionAfterCoverChange("Misma portada en todo el álbum")
                }
            }
        }
    }

    private fun reloadCollectionAfterCoverChange(msg: String) {
        val album = currentOpenedCollectionTitle ?: return
        lifecycleScope.launch(Dispatchers.IO) {
            allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
            val updated = MediaRepository.sortForAlbum(allTracks.filter { it.album.equals(album, ignoreCase = true) })
            withContext(Dispatchers.Main) {
                displayedTrackId = -1L
                AudioPlayerController.refreshTags(allTracks)
                currentCollectionTracks = updated
                playlistTrackAdapter.updateTracks(updated)
                val placeholder = AudioSettingsRepository.getDefaultCoverResId()
                val cover = updated.firstNotNullOfOrNull { it.albumArtUri }
                if (cover != null) Glide.with(this@MainActivity).load(cover).placeholder(placeholder).into(binding.ivPlaylistDetailCover)
                refreshLibraryView()
                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshPlaylistDetailUi(playlist: UserPlaylist) {
        binding.tvPlaylistDetailTitle.text = playlist.name

        val placeholder = AudioSettingsRepository.getDefaultCoverResId()
        binding.ivPlaylistDetailCover.setImageResource(placeholder)
        if (playlist.coverUri.isNotEmpty()) {
            val file = File(playlist.coverUri)
            if (file.exists() || playlist.coverUri.startsWith("content://") || playlist.coverUri.startsWith("http")) {
                Glide.with(this)
                    .load(if (file.exists()) file else playlist.coverUri)
                    .placeholder(placeholder)
                    .error(placeholder)
                    .into(binding.ivPlaylistDetailCover)
            }
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
            val tracks = db.getPlaylistTracks(playlist.id)
            val totalMinutes = tracks.sumOf { it.durationMs } / (1000 * 60)
            withContext(Dispatchers.Main) {
                binding.tvPlaylistDetailStats.text = AppLanguageManager.formatSongsMinutes(tracks.size, totalMinutes)
                if (playlist.coverUri.isEmpty()) {
                    val firstTrackWithArt = tracks.firstOrNull { it.albumArtUri != null }
                    if (firstTrackWithArt?.albumArtUri != null) {
                        Glide.with(this@MainActivity)
                            .load(firstTrackWithArt.albumArtUri)
                            .placeholder(placeholder)
                            .error(placeholder)
                            .into(binding.ivPlaylistDetailCover)
                    } else {
                        Glide.with(this@MainActivity).clear(binding.ivPlaylistDetailCover)
                        binding.ivPlaylistDetailCover.setImageResource(placeholder)
                    }
                }
                playlistTrackAdapter.updateTracks(tracks)
            }
        }
    }

    private fun showEditPlaylistNameDialog(playlist: UserPlaylist) {
        val input = EditText(this).apply {
            setText(playlist.name)
            setSingleLine()
            setPadding(48, 36, 48, 36)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Ubah Nama Playlist", "Renombrar lista"))
            .setView(input)
            .setPositiveButton(tr("Simpan", "Guardar")) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                        db.updatePlaylistName(playlist.id, newName)
                        val updated = db.getPlaylistById(playlist.id)
                        withContext(Dispatchers.Main) {
                            currentOpenedPlaylist = updated
                            updated?.let { refreshPlaylistDetailUi(it) }
                            loadPlaylists()
                        }
                    }
                }
            }
            .setNegativeButton(tr("Cancelar", "Cancelar"), null)
            .show()
    }

    private fun showPlaylistOptionsMenu(playlist: UserPlaylist) {
        val options = arrayOf(
            tr("Ubah Nama Playlist", "Renombrar lista"),
            tr("Ganti Foto Sampul / Logo", "Cambiar portada"),
            tr("Tambah Lagu ke Playlist", "Agregar canciones a la lista"),
            tr("Hapus Playlist", "Borrar lista")
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(playlist.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showEditPlaylistNameDialog(playlist)
                    1 -> {
                        currentOpenedPlaylist = playlist
                        pickPlaylistCoverLauncher.launch("image/*")
                    }
                    2 -> showAddTracksToPlaylistDialog(playlist)
                    3 -> {
                        MaterialAlertDialogBuilder(this)
                            .setTitle(tr("Hapus Playlist?", "¿Borrar lista?"))
                            .setMessage(tr("Apakah kamu yakin ingin menghapus playlist '${playlist.name}'?", "¿Seguro que quieres borrar la lista '${playlist.name}'?"))
                            .setPositiveButton(tr("Hapus", "Borrar")) { _, _ ->
                                lifecycleScope.launch(Dispatchers.IO) {
                                    val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                                    db.deletePlaylist(playlist.id)
                                    withContext(Dispatchers.Main) {
                                        if (currentOpenedPlaylist?.id == playlist.id) {
                                            closePlaylistDetail()
                                        }
                                        loadPlaylists()
                                        Toast.makeText(this@MainActivity, tr("Playlist dihapus", "Lista borrada"), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                            .setNegativeButton(tr("Cancelar", "Cancelar"), null)
                            .show()
                    }
                }
            }
            .show()
    }

    private fun showAddTracksToPlaylistDialog(playlist: UserPlaylist) {
        if (allTracks.isEmpty()) {
            Toast.makeText(this, tr("Tidak ada lagu di pustaka", "No hay canciones en la biblioteca"), Toast.LENGTH_SHORT).show()
            return
        }
        val currentTrackIds = playlist.trackIds.toSet()
        val availableTracks = allTracks.filter { !currentTrackIds.contains(it.id) }
        if (availableTracks.isEmpty()) {
            Toast.makeText(this, tr("Semua lagu sudah ada di playlist ini", "Todas las canciones ya están en esta lista"), Toast.LENGTH_SHORT).show()
            return
        }
        val titles = availableTracks.map { "${it.title} - ${it.artist}" }.toTypedArray()
        val checked = BooleanArray(titles.size)

        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Tambah Lagu ke ${playlist.name}", "Agregar canciones a ${playlist.name}"))
            .setMultiChoiceItems(titles, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton(tr("Tambahkan", "Agregar")) { _, _ ->
                val selectedTracks = availableTracks.filterIndexed { index, _ -> checked[index] }
                if (selectedTracks.isNotEmpty()) {
                    lifecycleScope.launch(Dispatchers.IO) {
                        val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                        for (trItem in selectedTracks) {
                            db.addTrackToPlaylist(playlist.id, trItem.id)
                        }
                        val updated = db.getPlaylistById(playlist.id)
                        withContext(Dispatchers.Main) {
                            currentOpenedPlaylist = updated
                            updated?.let { refreshPlaylistDetailUi(it) }
                            loadPlaylists()
                            Toast.makeText(this@MainActivity, tr("${selectedTracks.size} lagu ditambahkan", "${selectedTracks.size} canciones agregadas"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
            .setNegativeButton(tr("Cancelar", "Cancelar"), null)
            .show()
    }

    private fun showPlaylistTrackOptionsMenu(index: Int, track: AudioTrack) {
        val pl = currentOpenedPlaylist ?: return
        val isLiked = track.isLiked
        val likeOption = if (isLiked) tr("Hapus dari Disukai", "Quitar de Favoritas") else tr("Sukai Lagu", "Favorita")
        val options = arrayOf(
            tr("Hapus dari Playlist", "Quitar de la lista"),
            likeOption,
            tr("Tambahkan ke Antrean", "Agregar a la cola"),
            tr("Putar Berikutnya", "Reproducir después"),
            tr("Detail Format Audio", "Detalles del formato"),
            "Corregir datos de la canción"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(track.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                            db.removeTrackFromPlaylist(pl.id, track.id)
                            val updated = db.getPlaylistById(pl.id)
                            withContext(Dispatchers.Main) {
                                currentOpenedPlaylist = updated
                                updated?.let { refreshPlaylistDetailUi(it) }
                                loadPlaylists()
                                Toast.makeText(this@MainActivity, tr("Dihapus dari playlist", "Quitada de la lista"), Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    1 -> {
                        val newLiked = !isLiked
                        lifecycleScope.launch(Dispatchers.IO) {
                            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                            db.setTrackLiked(track.id, newLiked)
                            allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
                            withContext(Dispatchers.Main) {
                                refreshLibraryView()
                                val msg = if (newLiked) tr("Agregada a Favoritas", "Agregada a Favoritas") else tr("Quitada de Favoritas", "Quitada de Favoritas")
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    2 -> {
                        AudioPlayerController.addToQueue(track)
                        Toast.makeText(this, tr("Ditambahkan ke antrean", "Agregada a la cola"), Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        AudioPlayerController.playNext(track)
                        Toast.makeText(this, tr("Akan diputar berikutnya", "A continuación"), Toast.LENGTH_SHORT).show()
                    }
                    4 -> showTechnicalDetailsDialog(track)
                    5 -> showCorrectTagsDialog(track)
                }
            }
            .show()
    }

    private fun playCurrentPlaylist(shuffle: Boolean) {
        val tracks = playlistTrackAdapter.getTracks()
        if (tracks.isNotEmpty()) {
            val list = if (shuffle) tracks.shuffled() else tracks
            val plName = currentOpenedPlaylist?.name ?: currentOpenedCollectionTitle ?: "Playlist"
            val plId = currentOpenedPlaylist?.id
            AudioPlayerController.setPlaylist(list, 0, groupName = plName, playlistId = plId, kind = collectionKindLabel())
            Toast.makeText(this, tr("Memutar: $plName", "Reproduciendo: $plName"), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, tr("Daftar lagu masih kosong", "La lista de canciones está vacía"), Toast.LENGTH_SHORT).show()
        }
    }

    /* -------------------------------------------------------------
     * Disukai Screen (Page 5 in PDF)
     * ------------------------------------------------------------- */
    private fun openDisukaiScreen() {
        binding.viewHome.visibility = View.GONE
        binding.viewPlaylistDetail.visibility = View.GONE
        binding.viewQueue.visibility = View.GONE
        binding.viewLibrary.visibility = View.GONE
        binding.viewSearch.visibility = View.GONE
        binding.viewTerakhir.visibility = View.GONE
        binding.viewNewPlaylist.visibility = View.GONE
        binding.viewDisukai.visibility = View.VISIBLE

        loadLikedTracks()
    }

    private fun closeDisukaiScreen() {
        binding.viewDisukai.visibility = View.GONE
        binding.viewHome.visibility = View.VISIBLE
    }

    private fun loadLikedTracks() {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
            val liked = db.getLikedTracks()
            withContext(Dispatchers.Main) {
                likedAdapter.updateTracks(liked)
                binding.tvDisukaiCount.text = AppLanguageManager.formatSongsCount(liked.size)
                if (liked.isEmpty()) {
                    binding.layoutDisukaiEmpty.visibility = View.VISIBLE
                    binding.rvDisukaiTracks.visibility = View.GONE
                } else {
                    binding.layoutDisukaiEmpty.visibility = View.GONE
                    binding.rvDisukaiTracks.visibility = View.VISIBLE
                }
            }
        }
    }

    /* -------------------------------------------------------------
     * Terakhir Screen (Page 6 in PDF)
     * ------------------------------------------------------------- */
    private fun openTerakhirScreen() {
        binding.viewHome.visibility = View.GONE
        binding.viewPlaylistDetail.visibility = View.GONE
        binding.viewQueue.visibility = View.GONE
        binding.viewLibrary.visibility = View.GONE
        binding.viewSearch.visibility = View.GONE
        binding.viewDisukai.visibility = View.GONE
        binding.viewNewPlaylist.visibility = View.GONE
        binding.viewTerakhir.visibility = View.VISIBLE

        loadRecentlyPlayedTracks()
    }

    private fun closeTerakhirScreen() {
        binding.viewTerakhir.visibility = View.GONE
        binding.viewHome.visibility = View.VISIBLE
    }

    private fun loadRecentlyPlayedTracks() {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
            val recents = db.getRecentlyPlayedTracks(100)
            withContext(Dispatchers.Main) {
                recentTrackAdapter.updateTracks(recents)
                if (recents.isEmpty()) {
                    binding.layoutTerakhirEmpty.visibility = View.VISIBLE
                    binding.rvTerakhirTracks.visibility = View.GONE
                } else {
                    binding.layoutTerakhirEmpty.visibility = View.GONE
                    binding.rvTerakhirTracks.visibility = View.VISIBLE
                }
            }
        }
    }

    /* -------------------------------------------------------------
     * Playlist Baru Screen (Page 3 in PDF)
     * ------------------------------------------------------------- */
    private fun openNewPlaylistScreen() {
        binding.viewHome.visibility = View.GONE
        binding.viewPlaylistDetail.visibility = View.GONE
        binding.viewQueue.visibility = View.GONE
        binding.viewLibrary.visibility = View.GONE
        binding.viewSearch.visibility = View.GONE
        binding.viewDisukai.visibility = View.GONE
        binding.viewTerakhir.visibility = View.GONE
        binding.viewNewPlaylist.visibility = View.VISIBLE

        binding.etNewPlaylistName.setText("")
        selectedNewPlaylistTracks.clear()
        binding.tvNewPlaylistTracksSubtitle.text = tr("Belum ada lagu dipilih", "No hay canciones seleccionadas")
        binding.ivNewPlaylistCover.setImageResource(AudioSettingsRepository.getDefaultCoverResId())
    }

    private fun closeNewPlaylistScreen() {
        binding.viewNewPlaylist.visibility = View.GONE
        binding.viewHome.visibility = View.VISIBLE
    }

    /* -------------------------------------------------------------
     * Now Playing Options & Repeat UI
     * ------------------------------------------------------------- */
    private fun showNowPlayingOptionsMenu() {
        val cur = AudioPlayerController.playbackState.value.currentTrack
        val isLiked = cur?.isLiked == true
        val likeOption = if (isLiked) tr("Hapus dari Disukai", "Quitar de Favoritas") else tr("Sukai Lagu", "Favorita")
        val options = arrayOf(
            likeOption,
            tr("Pengaturan Equalizer", "Ajustes del ecualizador"),
            tr("Output Pipeline & Bit-Perfect", "Salida y Bit-Perfect"),
            tr("Detail Format Audio", "Detalles del formato"),
            "Corregir datos de la canción",
            "Volver a descargar la letra",
            "Ajustar tiempo de la letra",
            "Elegir otra versión de la letra"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(cur?.title ?: tr("Sedang Diputar", "Reproduciendo"))
            .setItems(options) { _, which ->
                when (which) {
                    0 -> binding.btnNowPlayingHeart.performClick()
                    1 -> startActivity(Intent(this, EqualizerActivity::class.java))
                    2 -> AudioOutputBottomSheet.show(this)
                    3 -> cur?.let { showTechnicalDetailsDialog(it) }
                    4 -> cur?.let { showCorrectTagsDialog(it) }
                    5 -> cur?.let {
                        if (!AudioSettingsRepository.isOnlineLyricsEnabled) {
                            Toast.makeText(this, "Activa \"Descargar letras\" en Ajustes", Toast.LENGTH_LONG).show()
                        } else {
                            LiveLyricsManager.forgetLyrics(this, it)
                            lyricsResultToastPending = true
                            currentLyricsTrackId = null
                            Toast.makeText(this, "Buscando la letra en LRCLIB…", Toast.LENGTH_SHORT).show()
                        }
                    }
                    6 -> cur?.let { showLyricOffsetDialog(it) }
                    7 -> cur?.let { chooseLyricsVersion(it) }
                }
            }
            .show()
    }

    private fun updateNowPlayingShuffleUi(on: Boolean) {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        if (on) {
            binding.btnNowPlayingShuffle.backgroundTintList = ColorStateList.valueOf(npAccent())
            binding.btnNowPlayingShuffle.imageTintList = ColorStateList.valueOf(onAccentFor(npAccent()))
        } else {
            binding.btnNowPlayingShuffle.backgroundTintList = ColorStateList.valueOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(scheme.surface, 182)
            )
            binding.btnNowPlayingShuffle.imageTintList = ColorStateList.valueOf(scheme.muted)
        }
    }

    /** Ajusta el tamaño de la portada al espacio libre para que la pantalla no necesite desplazarse. */
    private fun fitNowPlayingCover() {
        val sv = binding.svNowPlaying
        val content = sv.getChildAt(0) ?: return
        val card = binding.cardNowPlayingCover
        if (sv.height <= 0 || sv.width <= 0) return
        val dp = resources.displayMetrics.density
        content.measure(
            View.MeasureSpec.makeMeasureSpec(sv.width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val curCard = card.layoutParams.height
        val extra = sv.height - content.measuredHeight
        val maxSize = minOf((400 * dp).toInt(), sv.width - content.paddingStart - content.paddingEnd)
        val target = (curCard + extra).coerceIn((180 * dp).toInt(), maxSize)
        if (kotlin.math.abs(target - curCard) > 2) {
            card.layoutParams = card.layoutParams.apply { width = target; height = target }
        }
    }

    private fun updateNowPlayingRepeatUi(mode: RepeatMode) {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        if (mode != RepeatMode.OFF) {
            // ON: Antagonistic high-contrast solid accent pill
            binding.btnNowPlayingRepeat.backgroundTintList = ColorStateList.valueOf(npAccent())
            binding.ivNowPlayingRepeatIcon.imageTintList = ColorStateList.valueOf(onAccentFor(npAccent()))
            binding.tvNowPlayingRepeatText.setTextColor(onAccentFor(npAccent()))
            binding.tvNowPlayingRepeatText.text = tr("Ulangi", "Repetir")
        } else {
            // OFF: Frosted glass surface, muted text & icon letting album backdrop shine softly through
            val glassOff = ColorStateList.valueOf(
                androidx.core.graphics.ColorUtils.setAlphaComponent(scheme.surface, 182)
            )
            binding.btnNowPlayingRepeat.backgroundTintList = glassOff
            binding.ivNowPlayingRepeatIcon.imageTintList = ColorStateList.valueOf(scheme.muted)
            binding.tvNowPlayingRepeatText.setTextColor(scheme.muted)
            binding.tvNowPlayingRepeatText.text = tr("Ulangi", "Repetir")
        }
    }

    /* -------------------------------------------------------------
     * Track & Folder Options Menus (Page 2 Interactions)
     * ------------------------------------------------------------- */
    private fun showTrackOptionsDialog(index: Int, track: AudioTrack) {
        val isLiked = track.isLiked
        val likeOption = if (isLiked) tr("Hapus dari Disukai", "Quitar de Favoritas") else tr("Sukai Lagu (Disukai)", "Marcar como favorita")
        val options = arrayOf(
            likeOption,
            tr("Tambahkan ke Playlist", "Agregar a lista"),
            tr("Tambahkan ke Antrean", "Agregar a la cola"),
            tr("Putar Berikutnya", "Reproducir después"),
            tr("Detail Format Audio", "Detalles del formato"),
            "Corregir datos de la canción"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(track.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        val newLiked = !isLiked
                        lifecycleScope.launch(Dispatchers.IO) {
                            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
                            db.setTrackLiked(track.id, newLiked)
                            allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
                            withContext(Dispatchers.Main) {
                                refreshLibraryView()
                                val msg = if (newLiked) tr("Agregada a Favoritas", "Agregada a Favoritas") else tr("Quitada de Favoritas", "Quitada de Favoritas")
                                Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                    1 -> showAddToPlaylistDialog(track)
                    2 -> {
                        AudioPlayerController.addToQueue(track)
                        Toast.makeText(this, tr("Ditambahkan ke antrean", "Agregada a la cola"), Toast.LENGTH_SHORT).show()
                    }
                    3 -> {
                        AudioPlayerController.playNext(track)
                        Toast.makeText(this, tr("Akan diputar berikutnya", "A continuación"), Toast.LENGTH_SHORT).show()
                    }
                    4 -> showTechnicalDetailsDialog(track)
                    5 -> showCorrectTagsDialog(track)
                }
            }
            .show()
    }

    private fun showAddToPlaylistDialog(track: AudioTrack) {
        lifecycleScope.launch(Dispatchers.IO) {
            val db = HiresiaLibraryDatabase.getInstance(this@MainActivity)
            val playlists = db.getAllPlaylists()
            withContext(Dispatchers.Main) {
                val items = mutableListOf(tr("+ Buat Playlist Baru", "+ Crear lista nueva"))
                items.addAll(playlists.map { it.name })

                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(tr("Tambahkan ke Playlist", "Agregar a lista"))
                    .setItems(items.toTypedArray()) { _, which ->
                        if (which == 0) {
                            showCreatePlaylistDialog(trackToAdd = track)
                        } else {
                            val selected = playlists[which - 1]
                            lifecycleScope.launch(Dispatchers.IO) {
                                db.addTrackToPlaylist(selected.id, track.id)
                                withContext(Dispatchers.Main) {
                                    loadPlaylists()
                                    Toast.makeText(this@MainActivity, tr("Ditambahkan ke '${selected.name}'", "Agregada a '${selected.name}'"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    }
                    .show()
            }
        }
    }

    private fun showFolderItemOptionsMenu(item: FolderItem) {
        if (item.isDirectory) {
            val options = arrayOf(
                tr("Buka Folder", "Abrir carpeta"),
                tr("Putar Semua Lagu di Sini", "Reproducir todo aquí"),
                tr("🛑 Berhenti Scan (Hapus dari Pustaka)", "Detener escaneo (quitar de la biblioteca)")
            )
            MaterialAlertDialogBuilder(this)
                .setTitle(item.name)
                .setItems(options) { _, which ->
                    when (which) {
                        0 -> {
                            navigateIntoFolder(item.path)
                        }
                        1 -> {
                            lifecycleScope.launch(Dispatchers.IO) {
                                val folderSongs = allTracks.filter { it.path.startsWith(item.path) }
                                withContext(Dispatchers.Main) {
                                    if (folderSongs.isNotEmpty()) {
                                        AudioPlayerController.setPlaylist(folderSongs, 0)
                                        Toast.makeText(this@MainActivity, tr("Memutar ${folderSongs.size} lagu di folder ini", "Reproduciendo ${folderSongs.size} canciones de esta carpeta"), Toast.LENGTH_SHORT).show()
                                    } else {
                                        Toast.makeText(this@MainActivity, tr("Tidak ada lagu di folder ini", "No hay canciones en esta carpeta"), Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        }
                        2 -> {
                            MaterialAlertDialogBuilder(this)
                                .setTitle(tr("Berhenti Scan Folder?", "¿Detener el escaneo?"))
                                .setMessage(tr("Folder '${item.name}' dan seluruh lagunya akan dihapus dari pustaka aplikasi.", "La carpeta '${item.name}' y sus canciones se quitarán de la biblioteca de la app."))
                                .setPositiveButton(tr("Hapus & Berhenti Scan", "Quitar y detener escaneo")) { _, _ ->
                                    lifecycleScope.launch(Dispatchers.IO) {
                                        MediaRepository.removeFolderAndSongs(this@MainActivity, item)
                                        allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
                                        withContext(Dispatchers.Main) {
                                            if (currentFolderPath == item.path || currentFolderPath.startsWith(item.path)) {
                                                folderBackStack.clear()
                                                currentFolderPath = "ROOT"
                                            }
                                            Toast.makeText(this@MainActivity, tr("Folder '${item.name}' dihentikan dari scan", "Se detuvo el escaneo de '${item.name}'"), Toast.LENGTH_SHORT).show()
                                            loadMediaLibrary()
                                            loadFolderItems()
                                        }
                                    }
                                }
                                .setNegativeButton(tr("Cancelar", "Cancelar"), null)
                                .show()
                        }
                    }
                }
                .show()
        } else if (item.audioTrack != null) {
            showTrackOptionsDialog(0, item.audioTrack)
        }
    }

    private fun showTechnicalDetailsDialog(track: AudioTrack) {
        val dispPath = StoragePathUtils.getDisplayablePath(this, track.rawPath.ifEmpty { track.path })
        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Detail Teknis Format", "Detalles técnicos del formato"))
            .setMessage(
                tr(
                    """
                    Judul: ${track.title}
                    Artis: ${track.artist}
                    Album: ${track.album}
                    Format: ${track.technicalFormatString}
                    Lokasi: $dispPath
                    Ukuran: ${String.format(Locale.US, "%.2f MB", track.sizeBytes / (1024.0 * 1024.0))}
                    """.trimIndent(),
                    """
                    Title: ${track.title}
                    Artist: ${track.artist}
                    Album: ${track.album}
                    Format: ${track.technicalFormatString}
                    Location: $dispPath
                    Size: ${String.format(Locale.US, "%.2f MB", track.sizeBytes / (1024.0 * 1024.0))}
                    """.trimIndent()
                )
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun handleUsbIntent(intent: Intent?) {
        if (intent?.action == android.hardware.usb.UsbManager.ACTION_USB_DEVICE_ATTACHED) {
            val device = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(android.hardware.usb.UsbManager.EXTRA_DEVICE, android.hardware.usb.UsbDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(android.hardware.usb.UsbManager.EXTRA_DEVICE)
            }
            if (device != null && UsbAudioDeviceManager.isUsbAudioDevice(device)) {
                UsbAudioDeviceManager.connectDevice(device)
            }
        }
    }

    private fun handleIncomingAudioIntent(intent: Intent?) {
        val uri = intent?.data ?: return
        lifecycleScope.launch {
            val track = MediaRepository.importFromUri(this@MainActivity, uri)
            if (track != null) {
                MediaRepository.saveCustomTracks(this@MainActivity, listOf(track))
                allTracks = MediaRepository.loadLocalTracks(this@MainActivity)
                val idx = allTracks.indexOfFirst { it.path == track.path }
                AudioPlayerController.setPlaylist(allTracks, if (idx != -1) idx else 0)
                Toast.makeText(this@MainActivity, "Reproduciendo: ${track.title}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun formatDuration(durationMs: Long): String {
        val totalSeconds = (durationMs / 1000).toInt()
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.US, "%d:%02d", minutes, seconds)
    }

    override fun onDestroy() {
        audiophileVolumeController.release()
        super.onDestroy()
    }
}
