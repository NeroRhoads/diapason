# Diapasón

Reproductor de música para Android con salida **Bit-Perfect** a DAC USB: la canción llega al DAC tal como está en el archivo, sin pasar por la mezcla de Android.

## Qué hace

- Controlador USB propio (UAC1/UAC2) con sincronización al reloj del DAC.
- PCM hasta 384 kHz, FLAC, WAV, ALAC, WavPack, MP3, OGG y DSD (DoP, nativo o convertido a PCM).
- Volumen por hardware del DAC, con límite de seguridad opcional.
- Ecualizador paramétrico de 10 bandas (64 bits), importación de AutoEQ, Crossfeed y ReplayGain.
- Letras sincronizadas: tocar una línea salta a esa parte de la canción.
- Interfaz en español, sin anuncios ni cuentas.

## Internet

La app solo se conecta para buscar letras en [LRCLIB](https://lrclib.net) y únicamente cuando abres la letra de una canción que no la tiene guardada. Lo descargado se queda en el teléfono. Se puede apagar en **Ajustes > Descargar letras**.

## Compilar

GitHub Actions compila en cada cambio a `main` y publica `Diapason.apk` en el release `apk-ultima`. La firma sale de los Secrets `KEYSTORE_BASE64` y `KEYSTORE_PASSWORD`.

## Créditos

Diapasón es una versión modificada de [Hiresia](https://github.com/RyntDev/hiresia), de RyntDev, publicada con Licencia MIT. El aviso original se conserva en [LICENSE](LICENSE).

Las bibliotecas de terceros (ALAC, WavPack, dr_libs, stb_vorbis, AndroidX, Media3, Glide) y sus licencias están en [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
