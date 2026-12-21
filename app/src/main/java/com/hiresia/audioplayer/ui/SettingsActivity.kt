package com.hiresia.audioplayer.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.hiresia.audioplayer.R
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.hiresia.audioplayer.database.HiresiaLibraryDatabase
import com.hiresia.audioplayer.databinding.ActivitySettingsBinding
import com.hiresia.audioplayer.databinding.DialogScanLoadingBinding
import com.hiresia.audioplayer.engine.AudioPlayerController
import com.hiresia.audioplayer.engine.SleepTimerManager
import com.hiresia.audioplayer.repository.AppLanguageManager
import com.hiresia.audioplayer.repository.AppLanguageManager.tr
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.LibraryBackup
import com.hiresia.audioplayer.repository.MediaRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private val volumeController by lazy { AudiophileVolumeController(this) }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (volumeController.handleDispatchKeyEvent(event)) return true
        return super.dispatchKeyEvent(event)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeController.handleKeyDown(keyCode)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (volumeController.handleKeyUp(keyCode)) return true
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        volumeController.release()
        super.onDestroy()
    }

    private fun getDsdModeLabels(): Array<String> = arrayOf(
        tr("Konversi DSD ke PCM (176.4 kHz / 24-bit)", "Conversión de DSD a PCM (176.4 kHz / 24 bits)"),
        tr("DoP (DSD di Atas PCM) [Standar DAC]", "DoP (DSD sobre PCM) [estándar]"),
        tr("DSD Murni (Native Bitstream)", "DSD nativo (flujo directo)")
    )

    private fun getPaletteLabels(): Array<String> = arrayOf(
        tr("Obsidian Gold (Gelap)", "Acero (oscuro)"),
        tr("Zest Terang", "Cítrico claro"),
        tr("Aegean Terang", "Egeo claro")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        applyThemePalette()

        binding.btnBack.setOnClickListener { finish() }

        val db = HiresiaLibraryDatabase.getInstance(this)

        // Pindai Ulang Pustaka (dengan Animasi Loading)
        binding.rowRescanLibrary.setOnClickListener {
            startRescanWithLoadingDialog(db)
        }

        // Diapasón: repetidas y respaldo
        binding.rowDuplicates.setOnClickListener { startActivity(Intent(this, DuplicatesActivity::class.java)) }
        binding.rowBackupSave.setOnClickListener {
            val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
            launchPicker { backupSaveLauncher.launch("Diapason_respaldo_$day.zip") }
        }
        binding.rowBackupRestore.setOnClickListener {
            launchPicker { backupOpenLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }
        }

        // Folder Musik
        binding.rowMusicFolders.setOnClickListener {
            Toast.makeText(
                this,
                tr("Kelola folder musik melalui menu Pustaka", "Administra tus carpetas de música desde Biblioteca"),
                Toast.LENGTH_SHORT
            ).show()
        }

        fun updatePipelinePreview() {
            val isUsb = com.hiresia.audioplayer.usb.UsbAudioDeviceManager.connectedDac.value != null
            binding.tvPipelineChainPreview.text = AudioSettingsRepository.getPipelineChain(isUsb)
        }
        updatePipelinePreview()

        // 1. Mode Bit-Perfect (Jalur Murni)
        binding.switchBitPerfect.isChecked = AudioSettingsRepository.isBitPerfect
        binding.switchBitPerfect.setOnCheckedChangeListener { _, isChecked ->
            AudioPlayerController.setBitPerfectMode(isChecked)
            updatePipelinePreview()
            val msg = if (isChecked) {
                tr("Mode Bit-Perfect diaktifkan (DSP & EQ dilewati)", "Modo Bit-Perfect activado (sin DSP ni EQ)")
            } else {
                tr("Mode Bit-Perfect dinonaktifkan", "Modo Bit-Perfect desactivado")
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        // 2. Driver Hi-Res Langsung (Lewati Sistem)
        binding.switchHiResDriver.isChecked = AudioSettingsRepository.isHiResDriverEnabled
        binding.switchHiResDriver.setOnCheckedChangeListener { _, isChecked ->
            AudioPlayerController.setHiResDriverMode(isChecked)
            updatePipelinePreview()
            val msg = if (isChecked) {
                tr("Driver Hi-Res Langsung diaktifkan (lewati AudioFlinger)", "Controlador Hi-Res directo activado (sin mezclador de Android)")
            } else {
                tr("Driver Hi-Res Langsung dinonaktifkan", "Controlador Hi-Res directo desactivado")
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        // 2b. Gunakan DoP / DSD Murni Bila Didukung
        binding.switchDsdHiResWhenPossible.isChecked = AudioSettingsRepository.isDsdHiResWhenPossible
        binding.switchDsdHiResWhenPossible.setOnCheckedChangeListener { _, isChecked ->
            AudioSettingsRepository.isDsdHiResWhenPossible = isChecked
            AudioPlayerController.onDsdSettingChanged()
            val msg = if (isChecked) {
                tr("DoP / DSD Murni diaktifkan (pemutaran DSD bit-exact)", "DoP / DSD nativo activado (DSD sin cambios)")
            } else {
                tr("Konversi DSD ke PCM diaktifkan (EQ & DSP dapat digunakan)", "Conversión de DSD a PCM activada (EQ y DSP disponibles)")
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        // 3. Mode Eksklusif USB DAC
        binding.switchUsbExclusive.isChecked = AudioSettingsRepository.isUsbExclusiveEnabled
        binding.switchUsbExclusive.setOnCheckedChangeListener { _, isChecked ->
            AudioPlayerController.setUsbExclusiveMode(isChecked)
            updatePipelinePreview()
            val msg = if (isChecked) {
                tr("Mode Eksklusif USB DAC diaktifkan (notifikasi ponsel dibisukan)", "Modo exclusivo del DAC USB activado (notificaciones silenciadas)")
            } else {
                tr("Mode Eksklusif USB DAC dinonaktifkan", "Modo exclusivo del DAC USB desactivado")
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        // 3b. Mode Pemutaran DSD (USB DAC)
        binding.rowUsbDsdMode.setOnClickListener {
            val labels = getDsdModeLabels()
            val currentIdx = AudioSettingsRepository.usbDsdMode.coerceIn(0, labels.size - 1)
            MaterialAlertDialogBuilder(this)
                .setTitle(tr("Mode Pemutaran DSD (USB DAC)", "Modo de reproducción DSD (DAC USB)"))
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    AudioSettingsRepository.usbDsdMode = which
                    refreshDynamicLabels()
                    AudioPlayerController.onDsdSettingChanged()
                    dialog.dismiss()
                }
                .setNegativeButton(tr("Batal", "Cancelar"), null)
                .show()
        }

        // 3c. Blokir USB HID
        binding.switchBlockUsbHid.isChecked = AudioSettingsRepository.isBlockUsbHidEnabled
        binding.switchBlockUsbHid.setOnCheckedChangeListener { _, isChecked ->
            AudioSettingsRepository.isBlockUsbHidEnabled = isChecked
            val msg = if (isChecked) {
                tr("Blokir USB HID diaktifkan (pemicu palsu & asisten suara diblokir)", "Bloqueo de USB HID activado (sin activaciones fantasma del asistente)")
            } else {
                tr("Blokir USB HID dinonaktifkan", "Bloqueo de USB HID desactivado")
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        // 4. Navigasi ke Layar Baru: Sistem Volume Audiophile
        binding.rowVolumeCategoryMenu.setOnClickListener {
            startActivity(Intent(this, VolumeSettingsActivity::class.java))
        }

        // Ekualiser
        binding.rowEqualizer.setOnClickListener {
            startActivity(Intent(this, EqualizerActivity::class.java))
        }

        // Pengatur Waktu Tidur
        binding.rowSleepTimer.setOnClickListener {
            showSleepTimerDialog()
        }

        lifecycleScope.launch {
            SleepTimerManager.remainingSeconds.collect {
                if (SleepTimerManager.isActive.value) {
                    val scheme = AudioSettingsRepository.getCurrentScheme()
                    binding.tvSleepTimer.text = SleepTimerManager.getFormattedTime()
                    binding.tvSleepTimer.setTextColor(scheme.accent)
                } else {
                    binding.tvSleepTimer.text = tr("Mati", "Apagado")
                    binding.tvSleepTimer.setTextColor(ContextCompat.getColor(this@SettingsActivity, R.color.text_secondary))
                }
            }
        }

        // 5. Tampilan (Tema Gelap/Terang disatukan ke Palet Warna)
        binding.rowTheme.visibility = View.GONE

        binding.rowAccentColor.setOnClickListener {
            val labels = getPaletteLabels()
            val currentChoice = when (AudioSettingsRepository.paletteIndex) {
                AudioSettingsRepository.PALETTE_D_OBSIDIAN_GOLD -> 0
                AudioSettingsRepository.PALETTE_C_AEGEAN -> 2
                else -> 1
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(tr("Pilih Palet Warna", "Elige el tema de color"))
                .setSingleChoiceItems(labels, currentChoice) { dialog, which ->
                    val prevThemeMode = AudioSettingsRepository.themeMode
                    when (which) {
                        0 -> {
                            AudioSettingsRepository.paletteIndex = AudioSettingsRepository.PALETTE_D_OBSIDIAN_GOLD
                            AudioSettingsRepository.themeMode = AudioSettingsRepository.THEME_MODE_DARK
                        }
                        2 -> {
                            AudioSettingsRepository.paletteIndex = AudioSettingsRepository.PALETTE_C_AEGEAN
                            AudioSettingsRepository.themeMode = AudioSettingsRepository.THEME_MODE_LIGHT
                        }
                        else -> {
                            AudioSettingsRepository.paletteIndex = AudioSettingsRepository.PALETTE_B_ZAITUN
                            AudioSettingsRepository.themeMode = AudioSettingsRepository.THEME_MODE_LIGHT
                        }
                    }
                    dialog.dismiss()
                    if (prevThemeMode != AudioSettingsRepository.themeMode) {
                        AudioSettingsRepository.applyThemeMode()
                    } else {
                        refreshDynamicLabels()
                        applyThemePalette()
                    }
                }
                .setNegativeButton(tr("Batal", "Cancelar"), null)
                .show()
        }

        // 6. Bahasa Aplikasi / App Language (Indonesia & English)
        // Diapasón: solo español; se oculta la opción de idioma.
        binding.rowLanguage.visibility = android.view.View.GONE
        val languageLabels = arrayOf("Español")
        binding.rowLanguage.setOnClickListener {
            val currentLangIdx = if (AudioSettingsRepository.isEnglish) 1 else 0
            MaterialAlertDialogBuilder(this)
                .setTitle(tr("Pilih Bahasa Aplikasi", "Elige el idioma"))
                .setSingleChoiceItems(languageLabels, currentLangIdx) { dialog, which ->
                    AudioSettingsRepository.appLanguage = if (which == 1) "en" else "id"
                    refreshDynamicLabels()
                    AppLanguageManager.applyLanguageToViewTree(binding.root)
                    dialog.dismiss()
                    val msg = tr("Bahasa diubah ke Bahasa Indonesia", "Idioma cambiado a español")
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(tr("Batal", "Cancelar"), null)
                .show()
        }

        // 7. Dukungan & Masukan (Report Bug / Improve Hiresia & Donate)
        binding.switchArtistPhotos.isChecked = AudioSettingsRepository.isArtistPhotosEnabled
        binding.switchArtistPhotos.setOnCheckedChangeListener { _, checked ->
            AudioSettingsRepository.isArtistPhotosEnabled = checked
        }
        binding.switchHideShortTracks.isChecked = AudioSettingsRepository.isHideShortTracksEnabled
        binding.switchHideShortTracks.setOnCheckedChangeListener { _, checked ->
            AudioSettingsRepository.isHideShortTracksEnabled = checked
        }
        binding.switchGapless.isChecked = AudioSettingsRepository.isGaplessEnabled
        binding.switchGapless.setOnCheckedChangeListener { _, checked ->
            AudioSettingsRepository.isGaplessEnabled = checked
        }
        binding.switchOnlineLyrics.isChecked = AudioSettingsRepository.isOnlineLyricsEnabled
        binding.switchOnlineLyrics.setOnCheckedChangeListener { _, checked ->
            AudioSettingsRepository.isOnlineLyricsEnabled = checked
        }

        // Diapasón: sin formulario ni donaciones del autor original.
        binding.tvSectionDukungan.visibility = android.view.View.GONE
        binding.rowReportFeedback.visibility = android.view.View.GONE
        binding.rowDonate.visibility = android.view.View.GONE

        // 8. Tentang Aplikasi (GitHub Releases & Open-Source Licenses)
        binding.rowGithubReleases.setOnClickListener {
            openExternalUrl("https://github.com/NeroRhoads/diapason/releases/tag/apk-ultima")
        }

        binding.rowOpenSourceLicenses.setOnClickListener {
            showOpenSourceLicensesDialog()
        }

        refreshDynamicLabels()
        AppLanguageManager.applyLanguageToViewTree(binding.root)
    }

    private fun getAppVersionName(): String {
        return try {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.0"
        } catch (_: Exception) {
            "1.0.0"
        }
    }

    private fun showOpenSourceLicensesDialog() {
        val summary = tr(
            "Hiresia menggunakan library open-source berikut:\n\n" +
                "• Apple ALAC Decoder — Apache License 2.0\n" +
                "• WavPack 5.7.0 (David Bryant) — BSD 3-Clause\n" +
                "• dr_libs (dr_flac, dr_mp3, dr_wav) — Public Domain / MIT-0\n" +
                "• stb_vorbis (Sean Barrett) — MIT / Public Domain\n" +
                "• AndroidX, Material & Jetpack Media3 — Apache License 2.0\n" +
                "• Glide — BSD / MIT / Apache License 2.0\n" +
                "• LRCLIB — Layanan Lirik Sinkron Terbuka",
            "Diapasón está basado en Hiresia de RyntDev (Licencia MIT) y usa estas bibliotecas de código abierto:\n\n" +
                "• Apple ALAC Decoder — Apache License 2.0\n" +
                "• WavPack 5.7.0 (David Bryant) — BSD 3-Clause\n" +
                "• dr_libs (dr_flac, dr_mp3, dr_wav) — Public Domain / MIT-0\n" +
                "• stb_vorbis (Sean Barrett) — MIT / Public Domain\n" +
                "• AndroidX, Material & Jetpack Media3 — Apache License 2.0\n" +
                "• Glide — BSD / MIT / Apache License 2.0\n" +
                "• LRCLIB — servicio abierto de letras sincronizadas"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Lisensi Open-Source", "Licencias de código abierto"))
            .setMessage(summary)
            .setPositiveButton(tr("Tutup", "Cerrar"), null)
            .show()
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
        } catch (_: Exception) {
            Toast.makeText(
                this,
                tr("Tidak ada browser untuk membuka tautan", "No hay navegador para abrir el enlace"),
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshDynamicLabels()
        AppLanguageManager.applyLanguageToViewTree(binding.root)
    }

    private fun refreshDynamicLabels() {
        val db = HiresiaLibraryDatabase.getInstance(this)
        val folderCount = db.getFolderSearches().size
        binding.tvFolderCount.text = if (folderCount == 1) "1 carpeta" else "$folderCount carpetas"

        val dsdLabels = getDsdModeLabels()
        val dsdIdx = AudioSettingsRepository.usbDsdMode.coerceIn(0, dsdLabels.size - 1)
        binding.tvUsbDsdModeDesc.text = dsdLabels[dsdIdx]

        val scheme = AudioSettingsRepository.getCurrentScheme()
        binding.tvAccentColorDesc.text = when (AudioSettingsRepository.paletteIndex) {
            AudioSettingsRepository.PALETTE_D_OBSIDIAN_GOLD -> tr("Obsidian Gold (Gelap)", "Acero (oscuro)")
            AudioSettingsRepository.PALETTE_C_AEGEAN -> tr("Aegean Terang", "Egeo claro")
            else -> tr("Zest Terang", "Cítrico claro")
        }
        binding.tvAccentColorDesc.setTextColor(scheme.accent)

        binding.tvLanguageDesc.text = "Español"
        binding.tvLanguageDesc.setTextColor(scheme.accent)

        val ver = getAppVersionName()
        binding.tvAppInfo.text = tr(
            "Hiresia v$ver\nMesin Audio Native Hi-Res Bit-Perfect\nDikembangkan oleh RyntDev · Lisensi MIT",
            "Diapasón v$ver\nReproductor Hi-Res con salida Bit-Perfect\nBasado en Hiresia de RyntDev · Licencia MIT"
        )

        updateEqualizerSummaryText()
        if (!SleepTimerManager.isActive.value) {
            binding.tvSleepTimer.text = tr("Mati", "Apagado")
        }
    }

    private fun updateEqualizerSummaryText() {
        val eqOn = AudioSettingsRepository.isGraphicEqEnabled
        binding.tvEqualizer.text = if (eqOn) {
            AppLanguageManager.translateString(AudioSettingsRepository.activeEqPresetName)
        } else {
            tr("Mati", "Apagado")
        }
    }

    private val backupSaveLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/zip")
    ) { uri -> if (uri != null) saveBackup(uri) }

    private val backupOpenLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) confirmRestore(uri) }

    private fun launchPicker(open: () -> Unit) {
        try { open() } catch (_: Exception) {
            Toast.makeText(this, "No hay un explorador de archivos disponible", Toast.LENGTH_LONG).show()
        }
    }

    private fun workDialog(msg: String) = MaterialAlertDialogBuilder(this)
        .setMessage(msg).setCancelable(false).create().also { it.show() }

    private fun saveBackup(uri: android.net.Uri) {
        val dlg = workDialog("Guardando respaldo…")
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) { runCatching { LibraryBackup.export(applicationContext, uri) } }
            dlg.dismiss()
            res.onSuccess {
                MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle("Respaldo guardado")
                    .setMessage("Favoritas: ${it.favorites}\nListas: ${it.playlists}\nLetras, portadas y fotos: ${it.files}\n\nGuárdalo también fuera del teléfono por si lo pierdes.")
                    .setPositiveButton("Listo", null).show()
            }.onFailure {
                android.util.Log.e("Respaldo", "No se pudo guardar", it)
                // Un archivo a medias no debe parecer un respaldo bueno
                try { android.provider.DocumentsContract.deleteDocument(contentResolver, uri) } catch (_: Exception) {}
                Toast.makeText(this@SettingsActivity, "No se pudo guardar el respaldo: ${it.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun confirmRestore(uri: android.net.Uri) {
        MaterialAlertDialogBuilder(this)
            .setTitle("¿Restaurar este respaldo?")
            .setMessage("Se suman las favoritas, listas, letras, portadas y correcciones del archivo. Los ajustes de la app se reemplazan por los del respaldo, menos el nivel de volumen.\n\nLa música se detiene y Diapasón se reinicia al terminar.")
            .setPositiveButton("Restaurar") { _, _ -> restoreBackup(uri) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun restoreBackup(uri: android.net.Uri) {
        AudioPlayerController.pause()
        val dlg = workDialog("Restaurando respaldo…")
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val sum = LibraryBackup.restore(applicationContext, uri)
                    // Si faltan canciones (app recién instalada), se escanean las carpetas del respaldo
                    if (LibraryBackup.pendingCount(applicationContext) > 0) {
                        var last = 0L
                        MediaRepository.rescanLibraryFolders(applicationContext) { _, _, n ->
                            val now = SystemClock.elapsedRealtime()
                            if (now - last > 150) { last = now; runOnUiThread { dlg.setMessage("Escaneando tu música… $n canciones") } }
                        }
                        LibraryBackup.applyPending(applicationContext)
                    }
                    sum to LibraryBackup.pendingCount(applicationContext)
                }
            }
            dlg.dismiss()
            res.onSuccess { (sum, missing) ->
                val extra = if (missing > 0) "\n\n$missing datos son de canciones que no están en este teléfono. Se aplican solos cuando escanees su carpeta." else ""
                MaterialAlertDialogBuilder(this@SettingsActivity)
                    .setTitle("Respaldo restaurado")
                    .setMessage("Favoritas: ${sum.favorites}\nListas: ${sum.playlists}\nLetras, portadas y fotos: ${sum.files}$extra")
                    .setCancelable(false)
                    .setPositiveButton("Reiniciar Diapasón") { _, _ -> restartApp() }
                    .show()
            }.onFailure {
                android.util.Log.e("Respaldo", "No se pudo restaurar", it)
                val why = if (it is IllegalArgumentException) it.message else "el archivo no se pudo leer"
                Toast.makeText(this@SettingsActivity, "No se restauró: $why", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun restartApp() {
        packageManager.getLaunchIntentForPackage(packageName)?.component?.let { startActivity(Intent.makeRestartActivityTask(it)) }
        Runtime.getRuntime().exit(0)
    }

    private fun startRescanWithLoadingDialog(db: HiresiaLibraryDatabase) {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        val dlgBinding = DialogScanLoadingBinding.inflate(layoutInflater)
        dlgBinding.rootScanLoadingDialog.setBackgroundColor(scheme.surface)
        dlgBinding.tvScanLoadingTitle.setTextColor(scheme.text)
        dlgBinding.tvScanLoadingTitle.text = tr("Memindai Ulang Pustaka...", "Escaneando biblioteca...")
        dlgBinding.tvScanLoadingCount.setTextColor(scheme.accent)
        dlgBinding.tvScanLoadingCount.text = tr("0 lagu ditemukan", "0 canciones encontradas")
        dlgBinding.tvScanLoadingFile.setTextColor(scheme.muted)
        dlgBinding.tvScanLoadingFile.text = tr("Menyiapkan daftar folder...", "Preparando lista de carpetas...")
        dlgBinding.pbScanSpinner.indeterminateTintList = ColorStateList.valueOf(scheme.accent)
        dlgBinding.pbScanBar.indeterminateTintList = ColorStateList.valueOf(scheme.accent)
        dlgBinding.btnCancelScanLoading.backgroundTintList = ColorStateList.valueOf(scheme.surface2)
        dlgBinding.btnCancelScanLoading.setTextColor(scheme.text)
        dlgBinding.btnCancelScanLoading.text = tr("Batal", "Cancelar")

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
            var totalTracks = 0
            try {
                val tracks = MediaRepository.rescanLibraryFolders(this@SettingsActivity) { folderName, curFile, totalCount ->
                    totalTracks = totalCount
                    val now = SystemClock.elapsedRealtime()
                    if (now - lastUiUpdate >= 80L) {
                        lastUiUpdate = now
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed && dialog.isShowing) {
                                dlgBinding.tvScanLoadingTitle.text = tr("Memindai: $folderName", "Escaneando: $folderName")
                                dlgBinding.tvScanLoadingCount.text = tr("$totalCount lagu ditemukan", "$totalCount canciones encontradas")
                                dlgBinding.tvScanLoadingFile.text = curFile
                            }
                        }
                    }
                }
                totalTracks = tracks.size
            } finally {
                withContext(Dispatchers.Main) {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) {
                        dialog.dismiss()
                    }
                    refreshDynamicLabels()
                    MediaRepository.libraryDirty = true
                    val msg = if (MediaRepository.isScanAborted) {
                        tr("Pemindaian dihentikan ($totalTracks lagu tersimpan)", "Escaneo detenido ($totalTracks canciones guardadas)")
                    } else {
                        tr("Pustaka diperbarui ($totalTracks lagu)", "Biblioteca actualizada ($totalTracks canciones)")
                    }
                    Toast.makeText(this@SettingsActivity, msg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun applyThemePalette() {
        val scheme = AudioSettingsRepository.getCurrentScheme()
        val accent = scheme.accent

        if (AudioSettingsRepository.isObsidianGold) {
            binding.root.setBackgroundResource(R.drawable.bg_obsidian_ambient)
            window.statusBarColor = Color.parseColor("#2E2E30")
            window.navigationBarColor = scheme.page
        } else {
            binding.root.setBackgroundColor(scheme.page)
            window.statusBarColor = scheme.page
            window.navigationBarColor = scheme.page
        }

        binding.tvSettingsTitle.setTextColor(scheme.text)
        binding.btnBack.imageTintList = ColorStateList.valueOf(scheme.text)
        binding.divHeaderTop.setBackgroundColor(scheme.line)

        val container = binding.layoutSettingsContainer
        for (i in 0 until container.childCount) {
            val child = container.getChildAt(i)
            if (child.tag == "section_divider" || child.tag == "divider") {
                child.setBackgroundColor(scheme.line)
            }
        }

        val headers = listOf(
            binding.tvSectionPustaka,
            binding.tvSectionPemutaran,
            binding.tvSectionAudio,
            binding.tvSectionPipeline,
            binding.tvSectionVolume,
            binding.tvSectionTampilan,
            binding.tvSectionDukungan,
            binding.tvSectionTentang
        )
        headers.forEach { it.setTextColor(accent) }

        binding.tvPipelineChainPreview.setTextColor(scheme.text)
        binding.tvUsbDsdModeDesc.setTextColor(accent)
        binding.ivVolumeCategoryChevron.imageTintList = ColorStateList.valueOf(accent)
        binding.tvAccentColorDesc.setTextColor(accent)
        binding.tvLanguageDesc.setTextColor(accent)
        binding.tvReportFeedbackDesc.setTextColor(accent)
        binding.tvGithubReleasesDesc.setTextColor(accent)

        val uncheckedTrack = if (AudioSettingsRepository.themeMode == AudioSettingsRepository.THEME_MODE_DARK) {
            Color.parseColor("#3A3A3D")
        } else {
            Color.parseColor("#8E9382")
        }
        val trackStates = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf(
                accent,
                uncheckedTrack
            )
        )
        val thumbStates = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(-android.R.attr.state_checked)
            ),
            intArrayOf(
                scheme.onAccent,
                scheme.surface2
            )
        )

        val switches = listOf(
            binding.switchHideShortTracks,
            binding.switchGapless,
            binding.switchOnlineLyrics,
            binding.switchArtistPhotos,
            binding.switchBitPerfect,
            binding.switchHiResDriver,
            binding.switchDsdHiResWhenPossible,
            binding.switchUsbExclusive,
            binding.switchBlockUsbHid
        )
        switches.forEach { s ->
            s.trackTintList = trackStates
            s.thumbTintList = thumbStates
        }
    }

    private fun showSleepTimerDialog() {
        if (SleepTimerManager.isActive.value) {
            val finishTrackText = if (SleepTimerManager.finishTrackBeforeSleep) {
                tr("• Selesaikan lagu saat ini: Aktif", "• Terminar canción actual: sí")
            } else {
                tr("• Selesaikan lagu saat ini: Tidak (langsung berhenti)", "• Terminar canción actual: no (detener de inmediato)")
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(tr("Pengatur Waktu Tidur Aktif", "Temporizador activo"))
                .setMessage(tr("Sisa waktu: ${SleepTimerManager.getFormattedTime()}\n$finishTrackText", "Tiempo restante: ${SleepTimerManager.getFormattedTime()}\n$finishTrackText"))
                .setPositiveButton(tr("Matikan", "Apagar")) { _, _ ->
                    SleepTimerManager.cancel()
                    Toast.makeText(this, tr("Pengatur waktu tidur dimatikan", "Temporizador apagado"), Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(tr("Ubah Durasi", "Cambiar duración")) { _, _ ->
                    showSleepTimerOptionsDialog()
                }
                .setNeutralButton(tr("Tutup", "Cerrar"), null)
                .show()
        } else {
            showSleepTimerOptionsDialog()
        }
    }

    private fun showSleepTimerOptionsDialog() {
        val options = arrayOf(
            tr("15 Menit", "15 minutos"),
            tr("30 Menit", "30 minutos"),
            tr("45 Menit", "45 minutos"),
            tr("60 Menit", "60 minutos"),
            tr("Kustom (tentukan durasi sendiri)", "Personalizado (minutos)")
        )
        val durations = intArrayOf(15, 30, 45, 60, -1)

        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Atur Waktu Tidur", "Programar temporizador"))
            .setItems(options) { _, which ->
                val chosenMinutes = durations[which]
                if (chosenMinutes > 0) {
                    showSleepTimerConfirmationDialog(chosenMinutes)
                } else {
                    showCustomSleepTimerDialog()
                }
            }
            .setNegativeButton(tr("Batal", "Cancelar"), null)
            .show()
    }

    private fun showSleepTimerConfirmationDialog(minutes: Int) {
        val checkView = android.widget.CheckBox(this).apply {
            text = tr("Selesaikan lagu yang sedang diputar sebelum berhenti", "Terminar la canción actual antes de detener")
            isChecked = SleepTimerManager.finishTrackBeforeSleep
            setPadding(32, 24, 32, 24)
        }
        val container = android.widget.FrameLayout(this).apply {
            setPadding(48, 16, 48, 8)
            addView(checkView)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Mulai Waktu Tidur ($minutes menit)", "Iniciar temporizador ($minutes min)"))
            .setView(container)
            .setPositiveButton(tr("Mulai", "Iniciar")) { _, _ ->
                SleepTimerManager.start(this, minutes, checkView.isChecked)
                Toast.makeText(
                    this,
                    tr("Pengatur waktu tidur diatur ke $minutes menit", "Temporizador de $minutes minutos"),
                    Toast.LENGTH_SHORT
                ).show()
            }
            .setNegativeButton(tr("Batal", "Cancelar"), null)
            .show()
    }

    private fun showCustomSleepTimerDialog() {
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(48, 20, 48, 8)
        }

        val input = android.widget.EditText(this).apply {
            hint = tr("Contoh: 20 atau 90 menit", "Ejemplo: 20 o 90 minutos")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(SleepTimerManager.selectedMinutes.value.toString())
            setSelectAllOnFocus(true)
        }
        val checkBox = android.widget.CheckBox(this).apply {
            text = tr("Selesaikan lagu yang sedang diputar sebelum berhenti", "Terminar la canción actual antes de detener")
            isChecked = SleepTimerManager.finishTrackBeforeSleep
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 16
            }
        }

        layout.addView(input)
        layout.addView(checkBox)

        MaterialAlertDialogBuilder(this)
            .setTitle(tr("Masukkan Durasi Waktu Tidur", "Duración del temporizador"))
            .setView(layout)
            .setPositiveButton(tr("Mulai", "Iniciar")) { _, _ ->
                val mins = input.text.toString().trim().toIntOrNull()
                if (mins != null && mins in 1..720) {
                    SleepTimerManager.start(this, mins, checkBox.isChecked)
                    Toast.makeText(
                        this,
                        tr("Pengatur waktu tidur diatur ke $mins menit", "Temporizador de $mins minutos"),
                        Toast.LENGTH_SHORT
                    ).show()
                } else {
                    Toast.makeText(
                        this,
                        tr("Masukkan durasi antara 1 hingga 720 menit", "Escribe una duración de 1 a 720 minutos"),
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .setNegativeButton(tr("Batal", "Cancelar"), null)
            .show()
    }
}
