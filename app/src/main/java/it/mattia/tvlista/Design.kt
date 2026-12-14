package it.mattia.tvlista

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import coil.ImageLoader
import coil.disk.DiskCache
import coil.load
import coil.memory.MemoryCache
import okhttp3.OkHttpClient

/** Un tema: tutti i colori dell'interfaccia. */
class Th(
    val name: String,
    val bg: Int,        // sfondo principale
    val bg2: Int,       // sfondo in fondo (sfumatura)
    val surface: Int,   // carte e pulsanti
    val surface2: Int,  // carte più chiare, campi di testo
    val accent: Int,    // colore principale (focus, selezione)
    val onAccent: Int,  // testo sopra il colore principale
    val text: Int,
    val dim: Int        // testo secondario
)

object Themes {
    val all = listOf(
        Th("Notte", 0xFF0B1020.toInt(), 0xFF131B34.toInt(), 0xFF1B2440.toInt(), 0xFF263154.toInt(), 0xFF4CC2FF.toInt(), 0xFF04121F.toInt(), 0xFFFFFFFF.toInt(), 0xFF9AA7C7.toInt()),
        Th("Cinema", 0xFF0A0A0B.toInt(), 0xFF1A0B0D.toInt(), 0xFF1F1F24.toInt(), 0xFF2B2B32.toInt(), 0xFFE50914.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFA3A3AD.toInt()),
        Th("Oceano", 0xFF031A1F.toInt(), 0xFF08303A.toInt(), 0xFF0E3B47.toInt(), 0xFF16505F.toInt(), 0xFF2DD4BF.toInt(), 0xFF012A27.toInt(), 0xFFFFFFFF.toInt(), 0xFF8FC1C8.toInt()),
        Th("Aurora", 0xFF140A2B.toInt(), 0xFF2A1048.toInt(), 0xFF2D1A52.toInt(), 0xFF3E2574.toInt(), 0xFFF472B6.toInt(), 0xFF2A0A1C.toInt(), 0xFFFFFFFF.toInt(), 0xFFB9A7DA.toInt()),
        Th("Oro", 0xFF0B0B0A.toInt(), 0xFF1F1A0E.toInt(), 0xFF24201A.toInt(), 0xFF332D22.toInt(), 0xFFF5B301.toInt(), 0xFF1A1200.toInt(), 0xFFFFFFFF.toInt(), 0xFFB3A98F.toInt()),
        Th("Foresta", 0xFF07140D.toInt(), 0xFF0E2A1A.toInt(), 0xFF133323.toInt(), 0xFF1C4A33.toInt(), 0xFF4ADE80.toInt(), 0xFF05210F.toInt(), 0xFFFFFFFF.toInt(), 0xFF94BBA3.toInt()),
        Th("Chiaro", 0xFFF3F5F9.toInt(), 0xFFE2E8F2.toInt(), 0xFFFFFFFF.toInt(), 0xFFDDE3EF.toInt(), 0xFF2563EB.toInt(), 0xFFFFFFFF.toInt(), 0xFF0F172A.toInt(), 0xFF5B6784.toInt())
    )
    val names get() = all.map { it.name }
}

fun Int.withAlpha(a: Int): Int = (a shl 24) or (this and 0x00FFFFFF)

/** Rettangolo arrotondato (con bordo facoltativo). */
fun round(color: Int, radiusPx: Float, strokeColor: Int = 0, strokePx: Int = 0) = GradientDrawable().apply {
    setColor(color)
    cornerRadius = radiusPx
    if (strokePx > 0) setStroke(strokePx, strokeColor)
}

/** Sfondo a due stati: normale e con il focus. */
fun focusBg(normal: Int, focused: Int, radiusPx: Float, selected: Int = normal) = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), round(focused, radiusPx))
    addState(intArrayOf(android.R.attr.state_selected), round(selected, radiusPx))
    addState(intArrayOf(), round(normal, radiusPx))
}

/** Angoli arrotondati per qualsiasi vista (utile per le locandine). */
fun View.roundCorners(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(v: View, o: Outline) { o.setRoundRect(0, 0, v.width, v.height, radiusPx) }
    }
    clipToOutline = true
}

fun medium(): Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
fun light(): Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
fun bold(): Typeface = Typeface.create("sans-serif", Typeface.BOLD)

object Images {
    private var loader: ImageLoader? = null

    fun get(ctx: Context): ImageLoader = loader ?: ImageLoader.Builder(ctx.applicationContext)
        .okHttpClient {
            OkHttpClient.Builder().addInterceptor { c ->
                c.proceed(c.request().newBuilder().header("User-Agent", UA).build())
            }.build()
        }
        .memoryCache { MemoryCache.Builder(ctx.applicationContext).maxSizePercent(0.25).build() }
        .diskCache { DiskCache.Builder().directory(java.io.File(ctx.applicationContext.cacheDir, "coil")).maxSizeBytes(120L * 1024 * 1024).build() }
        .crossfade(180)
        .build().also { loader = it }

    /** Carica un'immagine con dissolvenza, cache su disco e segnaposto. */
    fun show(iv: ImageView, url: String, placeholder: Int) {
        if (!url.startsWith("http")) { iv.setImageDrawable(ColorDrawable(placeholder)); return }
        iv.load(url, get(iv.context)) {
            placeholder(ColorDrawable(placeholder))
            error(ColorDrawable(placeholder))
        }
    }
}
