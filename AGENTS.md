# Guía para agentes: Diapasón

App Android (Kotlin + motor nativo C++20) derivada de Hiresia. El paquete interno sigue siendo `com.hiresia.audioplayer` (los nombres JNI dependen de él); el ID de la app es `app.diapason.musica`.

## Reglas

- La interfaz es solo en español. Los textos se escriben como `tr("texto base", "texto en español")`; el segundo es el que se muestra (`AudioSettingsRepository.isEnglish` siempre es `true`). Los textos de los XML ya están en español.
- No tocar el motor de audio (`app/src/main/cpp/*`, `AudioDecoder.kt`, `UsbAudioDeviceManager.kt`) sin una razón concreta y probada con el DAC.
- Tema por defecto: Acero (oscuro), `PALETTE_D_OBSIDIAN_GOLD` en el código.
- Subir `versionCode` y `versionName` en cada versión; `versionName` es el título del release y Obtainium lo usa para detectar actualizaciones. Nunca subir keystores ni APKs.

## Mapa

- `cpp/usb_audio_driver.cpp`: controlador USB isócrono (cola de 32 URBs).
- `cpp/audio_engine.cpp`: hilo de audio (prioridad urgente), ring buffer, salida AAudio/USB.
- `engine/AudioPlayerController.kt`: reproducción, volumen, rutas USB/teléfono.
- `engine/LiveLyricsManager.kt`: letras (archivo `.lrc`, etiquetas, LRCLIB bajo demanda, guardadas en `filesDir/letras`).
- `repository/AudioSettingsRepository.kt`: ajustes y paletas.
- `repository/AppLanguageManager.kt`: traducción de textos base a español.
- `repository/OnlineMetadata.kt`: correcciones de etiquetas (`filesDir/correcciones.json`), MusicBrainz (máx. 1 petición/s) y fotos de artistas (`filesDir/artistas`).
- `repository/LibraryBackup.kt`: respaldo y restauración (.zip). `repository/DuplicateFinder.kt` + `ui/DuplicatesActivity.kt`: canciones repetidas. `repository/AutoLists.kt`: listas automáticas.
- `engine/QueueManager.kt`: cola por bloques. `engine/WaveformCache.kt` + `ui/views/WaveformView.kt`: forma de onda (`filesDir/ondas`). `ui/KaraokeActivity.kt`: karaoke a pantalla completa.
- `repository/PlayHistory.kt` (`historial.db`), `repository/ListeningStats.kt` y `ui/ListeningActivity.kt`: "Tu música".
- `ui/AlbumFixActivity.kt` + `repository/AlbumMatcher.kt`: corregir un álbum completo con MusicBrainz.
- `engine/PlaybackSession.kt`: última cola y posición (`filesDir/sesion.json`). `service/MediaWidgetProvider.kt`: widget (`widget_small.xml` / `widget_large.xml`).
- `ui/views/KaraokeLineView.kt`, `ui/views/VuMeterView.kt`: letra en vivo con barrido y medidor de nivel.
- `ui/`: pantallas (MainActivity, Settings, Equalizer, VolumeSettings, AudioOutputBottomSheet).
