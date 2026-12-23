# Diapasón

Reproductor de música para Android con salida **Bit-Perfect** a DAC USB: la canción llega al DAC tal como está en el archivo, sin pasar por la mezcla de Android. En español, sin anuncios, sin cuentas y sin rastreadores.

Requiere Android 8 o posterior y un teléfono de 64 bits (arm64).

## Qué hace

**Sonido**
- Controlador USB propio (UAC1/UAC2) con sincronización al reloj del DAC.
- PCM hasta 384 kHz. FLAC, WAV, ALAC, WavPack, MP3, OGG y DSD (DoP, nativo o convertido a PCM).
- Reproducción sin pausas entre canciones del mismo formato.
- Volumen por hardware del DAC, con límite de seguridad opcional y medidor de nivel.
- Ecualizador paramétrico de 10 bandas (64 bits), importación de AutoEQ, Crossfeed y ReplayGain.
- La insignia dice "Bit-perfect" solo si nada altera la señal, y "Ruta del audio" muestra cada paso.

**Pantalla de reproducción**
- Barra de avance con la forma de onda de la canción y colores tomados de la portada.
- Letra sincronizada con barrido, modo karaoke a pantalla completa, ajuste de tiempo por canción y varias versiones para elegir.

**Biblioteca**
- Álbumes en orden de disco y pista, varios artistas por canción y carpetas a elegir.
- Favoritas, Hi-Res, Más escuchadas, Mix del día y Para redescubrir.
- Corrección de datos con MusicBrainz, por canción o del álbum completo (con vista previa), y de portadas, sin modificar los archivos.
- Canciones repetidas: ocultarlas o borrarlas, siempre con confirmación.
- Respaldo y restauración en un archivo `.zip`.
- "Tu música": tiempo, artistas, canciones y álbumes más escuchados por semana, mes, año o en total. El historial se queda en el teléfono y se puede borrar.
- Widget de una fila o con portada grande, y al abrir la app retoma la última canción donde se quedó.

## Instalar y actualizar

Descarga `Diapason.apk` del release [apk-ultima](https://github.com/NeroRhoads/diapason/releases/tag/apk-ultima).

Con [Obtainium](https://github.com/ImranR98/Obtainium): agrega `https://github.com/NeroRhoads/diapason` y activa la opción de usar el **título del release como versión**. Siempre hay un solo release, con la misma etiqueta; el título es el número de versión.

## Privacidad

No hay analíticas ni servidores propios. La app solo se conecta para:

| Para qué | Servicio | Cuándo |
|---|---|---|
| Letras | [LRCLIB](https://lrclib.net) | Al ver una canción sin letra guardada |
| Fotos de artistas | MusicBrainz, Wikidata, Wikimedia Commons y Wikipedia | Al mostrar un artista sin foto guardada |
| Corregir datos y portadas | MusicBrainz y Cover Art Archive | Solo cuando lo pides |
| Corregir un álbum, si MusicBrainz falla | iTunes Search API (Apple) | Solo si tocas "Buscar en iTunes" |

Se envían el título, el artista, el álbum o la duración, según la búsqueda. Lo descargado se queda en el teléfono. Las letras y las fotos se apagan en Ajustes.

## Compilar

GitHub Actions compila en cada cambio a `main` y publica el APK en el release `apk-ultima`. Para compilar tu propia copia, crea los Secrets `KEYSTORE_BASE64` y `KEYSTORE_PASSWORD` con tu clave de firma y ajusta el alias en `app/build.gradle.kts`.

## Créditos

Diapasón es una versión modificada de [Hiresia](https://github.com/RyntDev/hiresia), de RyntDev, publicada con Licencia MIT. El aviso original se conserva en [LICENSE](LICENSE).

Las bibliotecas de terceros (ALAC, WavPack, dr_libs, stb_vorbis, AndroidX, Media3, Glide) y sus licencias están en [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md).
