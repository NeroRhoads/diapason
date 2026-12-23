package com.hiresia.audioplayer.ui

import android.net.Uri
import android.view.View
import android.widget.ImageView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.bitmap.CircleCrop
import com.hiresia.audioplayer.repository.AudioSettingsRepository
import com.hiresia.audioplayer.repository.MusicBrainz
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Diapasón: muestra la foto del artista (descargada y guardada en la app) o, si no hay,
 * la portada de uno de sus álbumes.
 */
object ArtistPhotoBinder {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private fun closed(v: View): Boolean {
        var c: android.content.Context? = v.context
        while (c is android.content.ContextWrapper) {
            if (c is android.app.Activity) return c.isDestroyed
            c = c.baseContext
        }
        return false
    }

    fun bind(img: ImageView, name: String, fallbackCover: Uri?, placeholder: Int, circle: Boolean, onShown: ((Boolean) -> Unit)? = null) {
        val ctx = img.context.applicationContext
        img.tag = name
        val cached = MusicBrainz.cachedPhoto(ctx, name)
        fun show(model: Any?) {
            // La foto puede llegar cuando la pantalla ya se cerró; Glide no admite cargar ahí
            if (img.tag != name || closed(img)) return
            if (model == null) {
                Glide.with(img).clear(img)
                img.setImageResource(placeholder)
                onShown?.invoke(false)
                return
            }
            var req = Glide.with(img).load(model).placeholder(placeholder).error(placeholder)
            // La fecha del archivo evita que se vea una foto anterior guardada en caché
            if (model is java.io.File) req = req.signature(com.bumptech.glide.signature.ObjectKey(model.lastModified()))
            (if (circle) req.transform(CircleCrop()) else req).into(img)
            img.visibility = View.VISIBLE
            onShown?.invoke(true)
        }
        if (cached != null) { show(cached); return }
        show(fallbackCover)
        if (!AudioSettingsRepository.isArtistPhotosEnabled) return
        scope.launch {
            val f = MusicBrainz.fetchArtistPhoto(ctx, name)
            if (f != null) show(f)
        }
    }
}
