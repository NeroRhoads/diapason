package com.hiresia.audioplayer.repository

import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView

/**
 * Traductor de la interfaz: los textos base (indonesio) se muestran en español.
 * Diapasón usa siempre español (ver AudioSettingsRepository.isEnglish).
 * Translates both XML-inflated view hierarchies and dynamic runtime strings instantaneously.
 */
object AppLanguageManager {

    val isEnglish: Boolean
        get() = AudioSettingsRepository.isEnglish

    fun tr(idText: String, enText: String): String {
        return if (isEnglish) enText else idText
    }

    fun formatSongsCount(count: Int): String {
        return if (isEnglish) {
            if (count == 1) "1 canción" else "$count canciones"
        } else {
            "$count lagu"
        }
    }

    fun formatSongsMinutes(songs: Int, mins: Long): String {
        return if (isEnglish) {
            val s = if (songs == 1) "1 canción" else "$songs canciones"
            val m = "$mins min"
            "$s · $m"
        } else {
            "$songs lagu · $mins menit"
        }
    }

    fun formatSongsHours(songs: Int, hours: Long): String {
        return if (isEnglish) {
            val s = if (songs == 1) "1 canción" else "$songs canciones"
            val h = if (hours == 1L) "1 h" else "$hours h"
            "$s · $h"
        } else {
            "$songs lagu · $hours jam"
        }
    }

    fun formatAlbumsCount(albums: Int): String {
        return if (isEnglish) {
            if (albums == 1) "1 álbum" else "$albums álbumes"
        } else {
            "$albums album"
        }
    }

    fun formatItemsCount(items: Int): String {
        return if (isEnglish) {
            if (items == 1) "1 elemento" else "$items elementos"
        } else {
            "$items item"
        }
    }

    private val ID_TO_EN: Map<String, String> = mapOf(
        // Main Navigation & Home (Beranda)
        "Beranda" to "Inicio",
        "Antrean" to "Cola",
        "Cari" to "Buscar",
        "Pustaka" to "Biblioteca",
        "Selamat pagi" to "Buenos días",
        "Selamat siang" to "Buenas tardes",
        "Selamat sore" to "Buenas tardes",
        "Selamat malam" to "Buenas noches",
        "Putar" to "Reproducir",
        "Acak" to "Aleatorio",
        "Lagu Disukai" to "Favoritas",
        "Semua favoritmu di satu tempat" to "Todas tus favoritas en un solo lugar",
        "Terakhir diputar" to "Escuchadas recientemente",
        "Terakhir" to "Recientes",
        "Lihat semua" to "Ver todo",
        "Album" to "Álbumes",
        "Artis" to "Artistas",
        "Playlist" to "Listas",
        "+ Baru" to "+ Nueva",
        "Belum ada playlist" to "Aún no hay listas",
        "Buat playlist pertamamu dari lagu di pustaka." to "Crea tu primera lista con canciones de tu biblioteca.",
        "Belum Ada Lagu" to "Aún no hay canciones",
        "Pilih Lagu" to "Elige una canción",
        "Pindai folder musik di Pustaka untuk memulai" to "Escanea una carpeta de música en Biblioteca para empezar",
        "Tidak diketahui" to "Desconocido",
        "Tambah lagu" to "Agregar canciones",
        "Buat playlist" to "Crear lista",
        "Playlist Baru" to "Lista nueva",
        "Playlist baru" to "Lista nueva",
        "Nama playlist" to "Nombre de la lista",
        "Contoh: Lagu malam" to "Ejemplo: Para la noche",
        "Belum ada lagu dipilih" to "No hay canciones seleccionadas",
        "Campuran" to "Mezcla",
        "Campuran Acak" to "Mezcla aleatoria",
        "Pencarian" to "Buscar",
        "Daftar Putar" to "Lista",

        // Library & Search & Queue
        "Pindai folder" to "Escanear carpeta",
        "Lagu" to "Canciones",
        "Folder" to "Carpetas",
        "Kembali" to "Atrás",
        "Cari judul atau artis" to "Buscar título o artista",
        "Cari lagu, artis, atau album..." to "Busca canciones, artistas o álbumes...",
        "Hapus semua" to "Borrar todo",
        "Antrean kosong" to "La cola está vacía",
        "Tambahkan lagu atau grup playlist untuk diputar berikutnya." to "Agrega canciones o listas para reproducir después.",
        "+ Tambah ke antrean" to "+ Agregar a la cola",
        "+ Tambah antrean" to "+ Agregar a la cola",
        "Tambah ke antrean" to "Agregar a la cola",
        "Pilih satu atau beberapa lagu dari pustaka" to "Elige una o varias canciones de tu biblioteca",
        "Grup playlist" to "Grupo de lista",
        "Tambahkan seluruh isi playlist sebagai satu grup" to "Agrega una lista completa como un solo grupo en la cola",
        "SEDANG DIPUTAR" to "REPRODUCIENDO",
        "BERIKUTNYA" to "A CONTINUACIÓN",
        "Disukai" to "Favoritas",
        "Terakhir Diputar" to "Escuchadas recientemente",
        "Hapus riwayat" to "Borrar historial",
        "Belum ada lagu disukai" to "Aún no hay favoritas",
        "Ketuk ikon hati pada lagu untuk menyimpannya di sini." to "Toca el corazón de cualquier canción para guardarla aquí.",
        "Sentuh ikon hati pada pemutar lagu untuk menambahkan ke daftar ini." to "Toca el corazón en el reproductor para agregar canciones aquí.",
        "Belum ada riwayat putar" to "Aún no hay historial",
        "Belum ada riwayat" to "Aún no hay historial",
        "Lagu yang kamu putar akan muncul di sini." to "Aquí aparecerán las canciones que escuches.",
        "Lagu yang kamu putar akan tercatat di sini." to "Aquí se guardarán las canciones que escuches.",

        // Mini Player & Now Playing
        "Pilih Lagu untuk Diputar" to "Elige una canción para reproducir",
        "Sedang diputar dari" to "Reproduciendo desde",
        "LIRIK" to "LETRA",
        "✕ Tutup" to "✕ Cerrar",
        "Ulangi" to "Repetir",

        // Volume Dialog
        "Kontrol Volume" to "Control de volumen",
        "Trim L/R" to "Ajuste I/D",
        "Trim L/R Hardware DAC" to "Ajuste I/D del DAC",
        "Tengah (0 dB)" to "Centro (0 dB)",
        "-∞ dB (Bisu)" to "-∞ dB (Silencio)",
        "0.0 dB (Maks.)" to "0.0 dB (Máx.)",
        "100% (Maks.)" to "100% (Máx.)",
        "0.0 dB (Terkunci)" to "0.0 dB (Fijo)",
        "BISU" to "SILENCIO",
        "- Langkah" to "- Paso",
        "+ Langkah" to "+ Paso",
        "VOLUME PERANGKAT KERAS DAC" to "VOLUMEN DEL DAC",
        "VOLUME PERANGKAT LUNAK" to "VOLUMEN POR SOFTWARE",
        "VOLUME SISTEM INTERNAL (BIT-PERFECT)" to "VOLUMEN INTERNO (BIT-PERFECT)",
        "TERKUNCI BIT-PERFECT (0 dB)" to "BIT-PERFECT FIJO (0 dB)",

        // Settings Screen (Pengaturan)
        "Pengaturan" to "Ajustes",
        "PUSTAKA MUSIK" to "BIBLIOTECA",
        "Folder Musik Terdaftar" to "Carpetas de música registradas",
        "Pindai Ulang Pustaka" to "Volver a escanear biblioteca",
        "Sembunyikan Audio Berdurasi Pendek" to "Ocultar audios cortos",
        "Abaikan rekaman singkat seperti nada dering atau suara notifikasi" to "Ignora clips cortos como tonos de llamada o de notificación",
        "PEMUTARAN & EFEK AUDIO" to "REPRODUCCIÓN Y EFECTOS",
        "Putar Tanpa Jeda (Gapless)" to "Reproducción sin pausas",
        "Sambung pergantian antarlagu secara mulus tanpa jeda hening" to "Pasa de una canción a otra sin silencios",
        "Ekualiser & Pemrosesan DSP" to "Ecualizador y DSP",
        "Pengatur Waktu Tidur" to "Temporizador",
        "Mati" to "Apagado",
        "DRIVER & KELUARAN AUDIO HI-RES" to "CONTROLADOR Y SALIDA HI-RES",
        "Mode Bit-Perfect (Jalur Murni)" to "Modo Bit-Perfect (ruta directa)",
        "Kirim data audio 100% murni tanpa perubahan (lewati DSP, EQ, dan volume perangkat lunak)" to "Envía el audio sin ningún cambio (sin DSP, EQ ni volumen por software)",
        "Driver Hi-Res Langsung (Lewati Sistem)" to "Controlador Hi-Res directo (sin pasar por Android)",
        "Lewati pencampur AudioFlinger Android 48 kHz melalui jalur AAudio HAL eksklusif" to "Evita el mezclador de 48 kHz de Android usando la ruta exclusiva de AAudio",
        "Gunakan DoP / DSD Murni Bila Didukung" to "Usar DoP / DSD nativo si el DAC lo admite",
        "Gunakan keluaran DoP atau DSD murni jika audio internal mendukung. Jika dimatikan, DSD diubah ke PCM agar ekualiser dan DSP dapat digunakan." to "Usa DoP o DSD nativo si el DAC lo admite. Apagado, el DSD se convierte a PCM para poder usar EQ y DSP.",
        "Mode Eksklusif USB DAC" to "Modo exclusivo del DAC USB",
        "Kirim aliran audio langsung ke perangkat keras USB DAC dan bisukan suara notifikasi ponsel" to "Envía el audio directo al DAC USB y silencia las notificaciones del teléfono",
        "Mode Pemutaran DSD (USB DAC)" to "Modo de reproducción DSD (DAC USB)",
        "Pilih metode pengiriman DSD sesuai dukungan perangkat keras USB DAC (Konversi ke PCM, DoP, atau DSD Murni)" to "Elige cómo enviar DSD a tu DAC USB (DSD a PCM, DoP o DSD nativo)",
        "Blokir USB HID" to "Bloquear USB HID",
        "Putus jalur sinyal kontrol USB HID agar pemicu palsu tidak membuka asisten suara secara tiba-tiba" to "Bloquea las señales de control USB HID para que el DAC no abra el asistente de voz por error",
        "JALUR PEMROSESAN AUDIO AKTIF" to "PROCESAMIENTO DE AUDIO ACTIVO",
        "SISTEM VOLUME AUDIOPHILE" to "SISTEMA DE VOLUMEN",
        "TAMPILAN ANTARMUKA" to "APARIENCIA",
        "Palet Warna" to "Tema de color",
        "Bahasa Aplikasi" to "Idioma",
        "DUKUNGAN & MASUKAN" to "SOPORTE",
        "Laporkan Bug & Saran" to "Reportar un error",
        "Kirim Masukan" to "Enviar comentarios",
        "Dukung Pengembang 😄" to "Apoyar al desarrollador",
        "TENTANG APLIKASI" to "ACERCA DE LA APP",
        "GitHub & Pembaruan" to "GitHub y actualizaciones",
        "Rilis" to "Versiones",
        "Lisensi Open-Source" to "Licencias de código abierto",

        // Volume Settings Screen (Sistem Volume Audiophile)
        "Sistem Volume Audiophile" to "Sistema de volumen",
        "Panel Volume" to "Panel de volumen",
        "STATUS MESIN VOLUME AKTIF" to "ESTADO DEL VOLUMEN",
        "Volume Perangkat Keras USB DAC" to "Volumen del DAC USB",
        "Volume Perangkat Lunak (DSP 64-bit)" to "Volumen por software (DSP de 64 bits)",
        "Volume Sistem Internal (Bit-Perfect 0.0 dB)" to "Volumen interno (Bit-Perfect 0.0 dB)",
        "Terkunci Bit-Perfect Murni (0.0 dB)" to "Bit-Perfect fijo (0.0 dB)",
        "1. KONTROL & TOMBOL VOLUME" to "1. CONTROLES Y BOTONES DE VOLUMEN",
        "Mode Kontrol Volume" to "Modo de volumen",
        "Langkah Perubahan Volume" to "Tamaño del paso de volumen",
        "Kendali Tombol Volume Fisik" to "Botones de volumen del teléfono",
        "Gunakan tombol volume fisik ponsel untuk mengatur volume USB DAC atau DSP secara langsung" to "Los botones de volumen del teléfono controlan directamente el volumen del DAC USB o del DSP",
        "Tutup Otomatis Panel Volume" to "Ocultar panel de volumen",
        "Sembunyikan jendela kontrol volume secara otomatis setelah 2,5 detik tidak disentuh" to "Oculta el panel de volumen tras 2.5 segundos sin usarlo",
        "2. VOLUME PERANGKAT KERAS (USB DAC)" to "2. VOLUMEN POR HARDWARE (DAC USB)",
        "Kurva Volume Perangkat Keras DAC" to "Curva de volumen del DAC",
        "Batas Aman Volume DAC (Maks. 80%)" to "Límite de seguridad del DAC (máx. 80%)",
        "Batasi puncak volume DAC pada 80% untuk melindungi pendengaran dan IEM sensitif. Matikan untuk membuka batas penuh 100% (0.0 dB)." to "Limita el volumen del DAC al 80% para cuidar tu oído y los IEM sensibles. Apágalo para llegar al 100% (0.0 dB).",
        "Sinkronisasi Paksa Volume DAC" to "Forzar sincronía de volumen del DAC",
        "Kirim penguatan kanal Kiri, Kanan, dan Utama secara bersamaan apabila suara DAC terasa berat sebelah" to "Envía a la vez el volumen izquierdo, derecho y general si el DAC suena desbalanceado",
        "Kendali Volume Saat Layar Mati (Android 12+)" to "Volumen con pantalla apagada (Android 12+)",
        "Jaga agar tombol volume fisik ponsel tetap merespons pengaturan USB DAC ketika layar mati" to "Los botones de volumen siguen controlando el DAC USB con la pantalla apagada",
        "3. PEMROSESAN & NORMALISASI SUARA" to "3. PROCESAMIENTO Y NORMALIZACIÓN",
        "Kurva Volume Perangkat Lunak" to "Curva de volumen por software",
        "Penghalus Kuantisasi (TPDF Dithering)" to "Dithering TPDF",
        "Pertahankan detail suara mikro saat volume perangkat lunak atau ekualiser aktif (otomatis dilewati saat Bit-Perfect)" to "Conserva los detalles finos cuando el volumen por software o el EQ están activos (no se usa en Bit-Perfect)",
        "Normalisasi Kenyaringan (ReplayGain)" to "Normalización de volumen (ReplayGain)",

        // Equalizer Screen (EqualizerActivity & activity_equalizer.xml)
        "Equalizer 64-bit PEQ" to "Ecualizador paramétrico de 64 bits",
        "Equalizer & DSP" to "Ecualizador y DSP",
        "Mode Bit-Perfect Aktif" to "Modo Bit-Perfect activo",
        "Nyalakan switch Equalizer untuk menerapkan 64-bit Parametric EQ dan efek DSP." to "Enciende el ecualizador para aplicar el EQ paramétrico y los efectos DSP de 64 bits.",
        "Mode Bit-Perfect Aktif — Aktifkan sakelar EQ di kanan atas jika ingin memproses suara dengan 64-bit Parametric EQ & DSP." to "Modo Bit-Perfect activo. Enciende el interruptor de EQ arriba a la derecha para usar el ecualizador paramétrico y el DSP de 64 bits.",
        "Vokal" to "Voz",
        "Bass" to "Graves",
        "Treble" to "Agudos",
        "Studio" to "Estudio",
        "Kustom" to "Personalizado",
        "Preamp" to "Preamp",
        "Preamp Gain" to "Ganancia del preamp",
        "Impor AutoEQ" to "Importar AutoEQ",
        "Import AutoEQ" to "Importar AutoEQ",
        "Simpan Preset" to "Guardar preajuste",
        "Preset Saya" to "Mis preajustes",
        "Preset: Normal. Ketuk label frekuensi/Q di bawah pita untuk atur Filter, Fc & Q." to "Perfil: Normal. Toca la frecuencia/Q bajo cualquier banda para editar filtro, Fc y Q.",
        "Fitur DSP Lanjutan (AutoGain, Crossfeed, Balance)" to "DSP avanzado (AutoGain, Crossfeed, Balance)",
        "AutoGain (Anti-Clipping)" to "AutoGain (anti-saturación)",
        "AutoGain Protection" to "Protección AutoGain",
        "Mencegah distorsi digital berdasarkan puncak kurva biquad gabungan + limiter transparan." to "Evita la distorsión digital calculando los picos del EQ, con un limitador transparente.",
        "Cegah kliping digital saat band EQ dinaikkan" to "Evita la saturación digital al subir bandas del EQ",
        "Binaural Crossfeed (Bauer Filter)" to "Crossfeed binaural (filtro Bauer)",
        "Crossfeed (Bauer Stereophonic)" to "Crossfeed (estéreo Bauer)",
        "Simulasi panggung speaker natural pada headphone" to "Simula en audífonos el escenario natural de unas bocinas",
        "Intensitas:" to "Intensidad:",
        "Intensitas: " to "Intensidad: ",
        "Stereo Balance" to "Balance estéreo",
        "Keseimbangan Kanal (L / R Balance)" to "Balance de canales (I / D)",
        "Tengah (Center)" to "Centro (0%)",
        "Tengah (Center 0%)" to "Centro (0%)",
        "Atur ulang" to "Restablecer",
        "Reset ke Default (Flat)" to "Restablecer (plano)",

        // Library Folders & Scan Dialogs
        "Pustaka Folder Musik" to "Carpetas de música",
        "Folder yang dipindai ke dalam pustaka Hiresia (C++ Engine)" to "Carpetas escaneadas en la biblioteca de Diapasón",
        "Siap memindai" to "Listo para escanear",
        "Hentikan" to "Detener",
        "Pindai Ulang" to "Volver a escanear",
        "Tutup" to "Cerrar",
        "Memindai Folder Musik..." to "Escaneando carpeta de música...",
        "Menyiapkan pemindaian..." to "Preparando escaneo...",
        "Batalkan" to "Cancelar",
        "DAC USB terputus — dialihkan ke Audio Internal" to "DAC USB desconectado: se cambió al audio del teléfono",
        "Koneksi USB DAC dipulihkan otomatis" to "Conexión con el DAC USB recuperada"
    )

    private val EN_TO_ID: Map<String, String> by lazy {
        val map = mutableMapOf<String, String>()
        for ((k, v) in ID_TO_EN) {
            if (!map.containsKey(v)) {
                map[v] = k
            }
        }
        map
    }

    fun translateString(raw: String): String {
        if (raw.isBlank()) return raw
        val trimmed = raw.trim()
        return if (isEnglish) {
            ID_TO_EN[trimmed] ?: translateDynamicPatternToEn(trimmed)
        } else {
            EN_TO_ID[trimmed] ?: translateDynamicPatternToId(trimmed)
        }
    }

    private fun translateDynamicPatternToEn(text: String): String {
        if (text.startsWith("Profil: ") && text.contains(". Ketuk label frekuensi/Q")) {
            val label = text.substringAfter("Profil: ").substringBefore(". Ketuk label frekuensi/Q")
            val enLabel = translateString(label)
            return "Perfil: $enLabel. Toca la frecuencia/Q bajo cualquier banda para editar filtro, Fc y Q."
        }
        if (text.startsWith("Kiri ") && text.endsWith("% (L)")) {
            return text.replaceFirst("Kiri ", "Izquierda ").replace("% (L)", "% (I)")
        }
        if (text.startsWith("Kanan ") && text.endsWith("% (R)")) {
            return text.replaceFirst("Kanan ", "Derecha ").replace("% (R)", "% (D)")
        }
        if (text.endsWith(" folder")) {
            val n = text.removeSuffix(" folder").trim()
            return if (n == "1") "1 carpeta" else "$n carpetas"
        }
        if (text.contains(" lagu") || text.contains(" menit") || text.contains(" jam") || text.contains(" album")) {
            return text
                .replace("1 album", "1 album")
                .replace(Regex("""(\d+)\s+album""")) { m ->
                    val n = m.groupValues[1]
                    if (n == "1") "1 álbum" else "$n álbumes"
                }
                .replace(Regex("""(\d+)\s+lagu\s+dipilih""")) { m ->
                    val n = m.groupValues[1]
                    if (n == "1") "1 canción seleccionada" else "$n canciones seleccionadas"
                }
                .replace(Regex("""(\d+)\s+lagu\s+ditemukan""")) { m ->
                    val n = m.groupValues[1]
                    if (n == "1") "1 canción encontrada" else "$n canciones encontradas"
                }
                .replace(Regex("""(\d+)\s+lagu""")) { m ->
                    val n = m.groupValues[1]
                    if (n == "1") "1 canción" else "$n canciones"
                }
                .replace(Regex("""(\d+)\s+menit""")) { m ->
                    val n = m.groupValues[1]
                    "$n min"
                }
                .replace(Regex("""(\d+)\s+jam""")) { m ->
                    val n = m.groupValues[1]
                    if (n == "1") "1 h" else "$n h"
                }
        }
        if (text.startsWith("EQ · ")) {
            val sub = text.removePrefix("EQ · ").trim()
            return "EQ · ${translateString(sub)}"
        }
        return text
    }

    private fun translateDynamicPatternToId(text: String): String {
        if (text.startsWith("Profile: ") && text.contains(". Tap the frequency/Q label")) {
            val label = text.substringAfter("Profile: ").substringBefore(". Tap the frequency/Q label")
            val idLabel = translateString(label)
            return "Profil: $idLabel. Ketuk label frekuensi/Q di bawah pita untuk atur Filter, Fc & Q."
        }
        if (text.startsWith("Left ") && text.endsWith("% (L)")) {
            return text.replaceFirst("Left ", "Kiri ")
        }
        if (text.startsWith("Right ") && text.endsWith("% (R)")) {
            return text.replaceFirst("Right ", "Kanan ")
        }
        if (text.endsWith(" folders")) {
            return text.removeSuffix(" folders").trim() + " folder"
        }
        if (text.contains(" song") || text.contains(" min") || text.contains(" hr") || text.contains(" album")) {
            return text
                .replace(Regex("""(\d+)\s+albums?""")) { m -> "${m.groupValues[1]} album" }
                .replace(Regex("""(\d+)\s+songs?\s+selected""")) { m -> "${m.groupValues[1]} lagu dipilih" }
                .replace(Regex("""(\d+)\s+songs?\s+found""")) { m -> "${m.groupValues[1]} lagu ditemukan" }
                .replace(Regex("""(\d+)\s+songs?""")) { m -> "${m.groupValues[1]} lagu" }
                .replace(Regex("""(\d+)\s+mins?""")) { m -> "${m.groupValues[1]} menit" }
                .replace(Regex("""(\d+)\s+hrs?""")) { m -> "${m.groupValues[1]} jam" }
        }
        if (text.startsWith("EQ · ")) {
            val sub = text.removePrefix("EQ · ").trim()
            return "EQ · ${translateString(sub)}"
        }
        return text
    }

    fun applyLanguageToViewTree(root: View?) {
        if (root == null) return
        if (root is TextView) {
            val curText = root.text?.toString() ?: ""
            if (curText.isNotEmpty()) {
                val translated = translateString(curText)
                if (translated != curText) {
                    root.text = translated
                }
            }
            if (root is EditText) {
                val curHint = root.hint?.toString() ?: ""
                if (curHint.isNotEmpty()) {
                    val translatedHint = translateString(curHint)
                    if (translatedHint != curHint) {
                        root.hint = translatedHint
                    }
                }
            }
        }
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                applyLanguageToViewTree(root.getChildAt(i))
            }
        }
    }
}
