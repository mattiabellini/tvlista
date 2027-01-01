package it.mattia.tvlista

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.SubtitleView
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.Locale
import kotlin.concurrent.thread

/** Barra di avanzamento disegnata a mano: posizione e parte già caricata. */
class Bar(ctx: Context) : View(ctx) {
    var pos = 0f
    var buf = 0f
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val r = RectF(0f, h * 0.3f, width.toFloat(), h * 0.7f)
        p.color = 0x55FFFFFF; c.drawRoundRect(r, h / 2, h / 2, p)
        p.color = 0x99FFFFFF.toInt(); c.drawRoundRect(RectF(0f, r.top, width * buf, r.bottom), h / 2, h / 2, p)
        p.color = 0xFF38BDF8.toInt(); c.drawRoundRect(RectF(0f, r.top, width * pos, r.bottom), h / 2, h / 2, p)
        c.drawCircle(width * pos, h / 2, h * 0.45f, p)
    }
}

/** Una impostazione che si cambia premendo OK: passa al valore successivo. */
class Opt(val key: String, val label: String, val values: List<String>, val def: Int)

@UnstableApi
class MainActivity : Activity() {
    companion object {
        /** Sopravvivono al ricaricamento dell'interfaccia (cambio dimensione testo ecc.). */
        var keepXt: Xtream? = null
        var webInst: Web? = null
        var reopenSettings = false
        val SCALES = floatArrayOf(0.7f, 0.85f, 1f, 1.2f)
    }

    private lateinit var store: Store
    private lateinit var player: ExoPlayer
    private lateinit var root: FrameLayout
    private lateinit var surface: SurfaceView
    private lateinit var aspect: AspectRatioFrameLayout
    private lateinit var subs: SubtitleView
    private lateinit var loginView: LinearLayout
    private lateinit var browseView: LinearLayout
    private lateinit var settingsView: ScrollView
    private lateinit var overlay: LinearLayout
    private lateinit var toast: TextView
    private lateinit var wait: TextView
    private lateinit var etServer: EditText
    private lateinit var etUser: EditText
    private lateinit var etPass: EditText
    private lateinit var loginMsg: TextView
    private lateinit var tabViews: List<TextView>
    private lateinit var catList: ListView
    private lateinit var chipRow: LinearLayout
    private lateinit var chipScroll: android.widget.HorizontalScrollView
    private lateinit var itemList: GridView
    private lateinit var title: TextView
    private lateinit var web: Web

    // anteprima in piccolo
    private lateinit var previewBox: LinearLayout
    private lateinit var pFrame: FrameLayout
    private lateinit var http: DefaultHttpDataSource.Factory
    private lateinit var meter: androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
    private var videoPreview = false
    private var previewEpg = ""
    private lateinit var pTitle: TextView
    private lateinit var pEpg: TextView
    private var previewItem: Item? = null

    // controlli del player
    private lateinit var ovTitle: TextView
    private lateinit var ovEpg: TextView
    private lateinit var ovBar: Bar
    private lateinit var ovTime: TextView
    private lateinit var btnPlay: TextView
    private lateinit var btnFav: TextView
    private lateinit var btnFormat: TextView
    private lateinit var btnSpeed: TextView
    private lateinit var seekBtns: List<TextView>
    private lateinit var extraSeek: List<TextView>

    private val ui = Handler(Looper.getMainLooper())
    private var xt: Xtream? = null
    private var mode = 0            // 0 accesso, 1 elenco, 2 schermo intero, 3 impostazioni
    private var tab = LIVE
    private var cats = listOf<Cat>()
    private var items = listOf<Item>()
    private var itemsTitle = ""
    private var backItems: List<Item>? = null
    private var backTitle = ""
    private var playing = listOf<Item>()
    private var idx = -1
    private var prevIdx = -1
    private var triedTs = false
    private val catCache = HashMap<Int, List<Cat>>()
    private val allCache = HashMap<Int, List<Item>>()
    private val catItemsCache = HashMap<String, List<Item>>()
    private var cacheStamp = System.currentTimeMillis()

    /** Dopo 2 ore le liste in memoria sono considerate vecchie: alla prossima apertura si riscaricano dal fornitore. */
    private fun scadiCache() {
        if (System.currentTimeMillis() - cacheStamp > 2 * 3600_000L) {
            catCache.clear(); allCache.clear(); catItemsCache.clear()
            cacheStamp = System.currentTimeMillis()
        }
    }

    private val aggiornaLista = object : Runnable {
        override fun run() { scadiCache(); ui.postDelayed(this, 30 * 60_000L) }
    }
    private var curCat: Cat? = null
    private var durMode = 0
    private lateinit var durBtn: TextView
    private val durNames = listOf("⏱ Durata", "⏱ Fino a 90 min", "⏱ 90–120 min", "⏱ Oltre 120 min")
    private var favKeys = setOf<String>()
    private var fitMode = 0
    private var speedIdx = 2
    private val speeds = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f)
    private var epgText = listOf<String>()
    private var epgAt = 0L
    private var tick = 0
    private var sc = 1f
    private lateinit var th: Th
    private lateinit var hero: FrameLayout
    private lateinit var heroImg: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroPlot: TextView
    private var heroFor: String = ""
    private val infoCache = HashMap<String, Info?>()
    private lateinit var searchBox: EditText
    private var searchRun: Runnable? = null
    private var searchSeq = 0
    private var askedUpdate = 0

    /** Si adatta allo schermo: riferimento 960x540 dp; ingrandisce o rimpicciolisce tutto in proporzione (in base al lato più stretto). */
    private val autoFit: Float by lazy {
        val m = resources.displayMetrics
        val w = maxOf(m.widthPixels, m.heightPixels) / m.density
        val h = minOf(m.widthPixels, m.heightPixels) / m.density
        minOf(w / 960f, h / 540f).coerceIn(0.6f, 1.6f)
    }
    /** Margine di sicurezza contro l'overscan: 4% della larghezza e 5% dell'altezza dello schermo reale, in pixel. */
    private val safeX: Int by lazy { (resources.displayMetrics.widthPixels * 0.04f).toInt() }
    private val safeY: Int by lazy { (resources.displayMetrics.heightPixels * 0.05f).toInt() }
    private fun dp(v: Int) = (v * resources.displayMetrics.density * sc * autoFit).toInt()
    private fun tsz(v: Float) = v * sc * autoFit

    private val options = listOf(
        Opt("theme", "Tema", Themes.names, 0),
        Opt("hero", "Dettagli del film o della serie in alto", listOf("No", "Sì"), 1),
        Opt("adult", "Contenuti per adulti", listOf("Nascosti", "Visibili"), 0),
        Opt("scale", "Dimensione di testi e pulsanti", listOf("Molto piccola", "Piccola", "Normale", "Grande"), 2),
        Opt("view_vod", "Visualizzazione (diretta, film e serie)", listOf("Elenco", "Griglia"), 1),
        Opt("thumb", "Dimensione delle anteprime in griglia", listOf("Piccole", "Medie", "Grandi"), 1),
        Opt("preview", "Anteprima video dei canali (un clic = piccola, due = schermo intero)", listOf("No", "Sì"), 1),
        Opt("resume", "Riprendi film ed episodi da dove eri", listOf("No", "Sì"), 1),
        Opt("fit", "Formato schermo predefinito", listOf("Adatta", "Riempi", "Zoom"), 0),
        Opt("ctl", "I controlli restano sullo schermo per", listOf("4 secondi", "7 secondi", "12 secondi"), 1),
        Opt("ovcolor", "Controlli: colore di sfondo", listOf("Nero", "Blu notte", "Grigio scuro", "Viola scuro"), 0),
        Opt("ovalpha", "Controlli: trasparenza dello sfondo (0% = invisibile)", (0..10).map { "${it * 10}%" }, 9),
        Opt("lang", "Lingua audio preferita", listOf("Automatica", "Italiano", "Inglese"), 0)
    )

    private fun opt(key: String) = options.first { it.key == key }.let { store.int(key, it.def) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        store = Store(this)
        sc = SCALES[opt("scale").coerceIn(0, SCALES.size - 1)]
        th = Themes.all[opt("theme").coerceIn(0, Themes.all.size - 1)]
        favKeys = store.favKeys()
        fitMode = opt("fit")

        root = FrameLayout(this)
        root.setBackgroundColor(Color.BLACK)
        root.isFocusable = true
        surface = SurfaceView(this)
        aspect = AspectRatioFrameLayout(this)
        aspect.addView(surface, FrameLayout.LayoutParams(-1, -1))
        subs = SubtitleView(this)
        applyFit()
        Xtream.cacheDir = java.io.File(cacheDir, "api").also { it.mkdirs() }
        thread { cleanCaches() }

        // Ordine di sovrapposizione: elenco, impostazioni, accesso, VIDEO (unico), sottotitoli, controlli.
        buildBrowse()
        buildSettings()
        buildLogin()
        root.addView(aspect, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))
        aspect.visibility = View.GONE
        root.addView(subs, FrameLayout.LayoutParams(-1, -1))
        buildOverlay()

        toast = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = tsz(22f)
            setBackgroundColor(0xCC000000.toInt())
            setPadding(dp(18), dp(10), dp(18), dp(10)); visibility = View.GONE
        }
        root.addView(toast, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { setMargins(dp(24), dp(24), dp(24), 0) })
        wait = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = tsz(26f); text = "⏳ Carico…"
            setBackgroundColor(0xCC000000.toInt())
            setPadding(dp(22), dp(12), dp(22), dp(12)); visibility = View.GONE
        }
        root.addView(wait, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        setContentView(root)

        http = DefaultHttpDataSource.Factory()
            .setUserAgent(UA)
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10000)
            .setReadTimeoutMs(20000)
        // Parte con poco buffer per iniziare prima.
        val lc = androidx.media3.exoplayer.DefaultLoadControl.Builder().setBufferDurationsMs(10000, 40000, 800, 1500).build()
        meter = androidx.media3.exoplayer.upstream.DefaultBandwidthMeter.getSingletonInstance(this)
        player = ExoPlayer.Builder(this).setLoadControl(lc).setBandwidthMeter(meter).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build()
        player.setVideoSurfaceView(surface)
        val lang = listOf(null, "it", "en")[opt("lang").coerceIn(0, 2)]
        if (lang != null) player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setPreferredAudioLanguage(lang).build()
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                if (mode == 2) wait.visibility = if (state == Player.STATE_BUFFERING) View.VISIBLE else View.GONE
                if (mode == 1 && previewItem != null) {
                    if (state == Player.STATE_BUFFERING) pEpg.text = "⏳ Carico…"
                    else if (state == Player.STATE_READY) pEpg.text = previewEpg
                }
                if (state == Player.STATE_ENDED && mode == 2) {
                    playing.getOrNull(idx)?.let { store.setPos(it, 0) }
                    if (playing.getOrNull(idx)?.kind == EP && idx + 1 < playing.size) play(playing, idx + 1)
                }
            }
            override fun onVideoSizeChanged(v: VideoSize) {
                if (v.height > 0) {
                    val r = v.width * v.pixelWidthHeightRatio / v.height
                    aspect.setAspectRatio(r)
                }
            }
            override fun onCues(cueGroup: CueGroup) { subs.setCues(if (mode == 2) cueGroup.cues else emptyList()) }
            override fun onPlayerError(error: PlaybackException) {
                val cur = playing.getOrNull(idx)
                if (cur != null && cur.kind == LIVE && !triedTs) {
                    triedTs = true
                    startUrl(xt!!.url(cur, "ts"))
                } else {
                    wait.visibility = View.GONE
                    if (mode == 1 && previewItem != null) pEpg.text = "Non disponibile, riprova"
                    flash("Non disponibile")
                }
            }
        })

        web = webInst ?: Web(store) { _, _, _ -> }.also { webInst = it }
        web.onLogin = { s, u, p -> ui.post { etServer.setText(s); etUser.setText(u); etPass.setText(p); doLogin() } }
        web.onSearch = { q -> ui.post { if (::searchBox.isInitialized) searchBox.setText(q) } }
        web.start()
        ui.post(ticker)

        // Prima installazione: non c'è niente di "nuovo" da annunciare.
        if (store.server.isBlank() && store.int("seen", 0) == 0) store.setInt("seen", versionNow())
        val kept = keepXt
        if (kept != null) {
            xt = kept
            kept.adult = opt("adult") == 1
            showBrowse(false)
            if (reopenSettings) { reopenSettings = false; showSettings() }
        } else if (store.server.isNotBlank() && store.user.isNotBlank()) {
            etServer.setText(store.server); etUser.setText(store.user); etPass.setText(store.pass)
            doLogin()
        } else showLogin("")
    }

    // ---------- viste ----------

    private fun btnBg(): StateListDrawable {
        fun box(c: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(10).toFloat() }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), box(0xFF38BDF8.toInt()))
            addState(intArrayOf(android.R.attr.state_selected), box(0xFF1D4ED8.toInt()))
            addState(intArrayOf(), box(0xFF1E293B.toInt()))
        }
    }

    /** Pulsante a pillola: colore del tema, si illumina e si ingrandisce un po' con il focus. */
    private fun button(text: String, hPad: Int = 22, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = tsz(18f)
        typeface = medium()
        setTextColor(th.text)
        gravity = Gravity.CENTER
        setSingleLine()
        setPadding(dp(hPad), dp(10), dp(hPad), dp(10))
        background = focusBg(th.surface, th.accent, dp(24).toFloat(), th.accent.withAlpha(0x66))
        isFocusable = true
        isClickable = true
        setOnClickListener { onClick() }
        setOnFocusChangeListener { v, f ->
            (v as TextView).setTextColor(if (f) th.onAccent else th.text)
            v.animate().scaleX(if (f) 1.05f else 1f).scaleY(if (f) 1.05f else 1f).setDuration(120).start()
        }
    }

    private fun field(hint: String, type: Int) = EditText(this).apply {
        this.hint = hint
        inputType = type
        textSize = tsz(20f)
        setTextColor(th.text)
        setHintTextColor(th.dim)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), round(th.surface2, dp(14).toFloat(), th.accent, dp(2)))
            addState(intArrayOf(), round(th.surface2, dp(14).toFloat()))
        }
        setPadding(dp(18), dp(14), dp(18), dp(14))
        setSingleLine()
    }

    private fun qr(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
        for (x in 0 until size) for (y in 0 until size) bmp.setPixel(x, y, if (m[x, y]) Color.BLACK else Color.WHITE)
        return bmp
    }

    private fun buildLogin() {
        loginView = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(th.bg, th.bg2))
            setPadding(maxOf(dp(80), safeX), maxOf(dp(30), safeY), maxOf(dp(80), safeX), maxOf(dp(30), safeY))
        }
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL }
        left.addView(TextView(this).apply { text = "📺 Extra TV"; textSize = tsz(36f); typeface = bold(); setTextColor(th.text) })
        left.addView(TextView(this).apply {
            text = "Inserisci i dati del tuo servizio"; textSize = tsz(18f); setTextColor(th.dim)
            setPadding(0, dp(4), 0, dp(14))
        })
        etServer = field("Indirizzo server o link completo", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        etUser = field("Nome utente", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS)
        etPass = field("Password", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        val lp = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }
        left.addView(etServer, lp)
        left.addView(etUser, lp)
        left.addView(etPass, lp)
        loginMsg = TextView(this).apply { textSize = tsz(18f); setTextColor(0xFFF87171.toInt()); setPadding(0, dp(8), 0, dp(8)) }
        left.addView(loginMsg)
        left.addView(button("Accedi") { doLogin() }, LinearLayout.LayoutParams(-1, -2))
        loginView.addView(left, LinearLayout.LayoutParams(0, -2, 1f))

        val right = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(50), 0, 0, 0) }
        val addr = "http://${localIp()}:8080"
        right.addView(ImageView(this).apply { setImageBitmap(qr(addr, 360)); background = round(Color.WHITE, dp(18).toFloat()); setPadding(dp(10), dp(10), dp(10), dp(10)) }, LinearLayout.LayoutParams(dp(250), dp(250)))
        right.addView(TextView(this).apply {
            text = "Più comodo dal telefono:\ninquadra il QR (stessa rete Wi-Fi)\ne inserisci link, utente e password.\n\n$addr"
            textSize = tsz(16f); setTextColor(th.accent); gravity = Gravity.CENTER; setPadding(0, dp(12), 0, 0)
        })
        loginView.addView(right, LinearLayout.LayoutParams(-2, -2))
        root.addView(loginView, FrameLayout.LayoutParams(-1, -1))
        loginView.visibility = View.GONE
    }

    private fun buildBrowse() {
        browseView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(th.bg, th.bg2))
            // margine di sicurezza: le TV vecchie tagliano i bordi dell'immagine (overscan)
            setPadding(safeX, safeY, safeX, safeY)
        }
        val bar =LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val names = listOf("📺 Diretta" to LIVE, "🎬 Film" to VOD, "📚 Serie" to SERIE)
        bar.addView(TextView(this).apply { text = "EXTRA"; textSize = tsz(26f); typeface = bold(); setTextColor(th.accent); setPadding(0, 0, dp(6), 0) })
        bar.addView(TextView(this).apply { text = "TV"; textSize = tsz(26f); typeface = light(); setTextColor(th.text); setPadding(0, 0, dp(26), 0) })
        tabViews = names.map { (n, t) -> button(n, 16) { selectTab(t) } }
        val m = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(8), 0) }
        tabViews.forEach { bar.addView(it, m) }
        searchBox = field("🔎 Cerca ovunque", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).apply {
            textSize = tsz(18f); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) {
                    val q = s?.toString()?.trim() ?: ""
                    searchRun?.let { r -> ui.removeCallbacks(r) }
                    val r = Runnable { search(q) }
                    searchRun = r
                    ui.postDelayed(r, 350)
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
            setOnEditorActionListener { v, _, _ ->
                (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                itemList.requestFocus(); true
            }
            setOnClickListener { (getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(this, 0) }
            setOnFocusChangeListener { _, has ->
                if (has && text.isNullOrEmpty()) title.text = "📱 Scrivi dal telefono (stesso Wi-Fi): http://${localIp()}:8080"
            }
        }
        // la ricerca occupa lo spazio che resta (mai più largo dello schermo), così Impostazioni non esce mai
        searchBox.minWidth = dp(120); searchBox.maxWidth = dp(320); searchBox.maxLines = 1
        bar.addView(searchBox, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(8), 0, dp(8), 0) })
        durBtn = button(durNames[0], 12) {
            durMode = (durMode + 1) % durNames.size
            durBtn.text = durNames[durMode]
            search(searchBox.text.toString().trim())
        }
        bar.addView(durBtn, LinearLayout.LayoutParams(-2, -2))
        bar.addView(button("⚙ Impostazioni", 16) { showSettings() }, LinearLayout.LayoutParams(-2, -2).apply { setMargins(dp(8), 0, 0, 0) })
        browseView.addView(bar, LinearLayout.LayoutParams(-1, -2))

        title = TextView(this).apply { textSize = tsz(16f); typeface = medium(); setTextColor(th.accent); setPadding(dp(4), dp(8), 0, dp(6)) }
        browseView.addView(title, LinearLayout.LayoutParams(-1, -2))

        // pannello in alto con locandina grande, titolo e trama dell'elemento selezionato
        hero = FrameLayout(this).apply { visibility = View.GONE; roundCorners(dp(18).toFloat()); setBackgroundColor(th.surface) }
        heroImg = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0.8f }
        hero.addView(heroImg, FrameLayout.LayoutParams(-1, -1))
        val heroShade = View(this).apply { background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(th.bg.withAlpha(0xEE), th.bg.withAlpha(0x00))) }
        hero.addView(heroShade, FrameLayout.LayoutParams(-1, -1))
        val heroCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(10), dp(20), dp(10)); gravity = Gravity.CENTER_VERTICAL }
        heroTitle = TextView(this).apply { textSize = tsz(24f); typeface = bold(); setTextColor(th.text); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END }
        heroMeta = TextView(this).apply { textSize = tsz(15f); setTextColor(th.accent); setSingleLine(); setPadding(0, dp(2), 0, dp(4)) }
        heroPlot = TextView(this).apply { textSize = tsz(14f); setTextColor(th.dim); maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        heroCol.addView(heroTitle); heroCol.addView(heroMeta); heroCol.addView(heroPlot)
        hero.addView(heroCol, FrameLayout.LayoutParams(-1, -1))
        browseView.addView(hero, LinearLayout.LayoutParams(-1, dp(150)).apply { setMargins(0, 0, 0, dp(10)) })

        chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(4), dp(4), dp(4), dp(8)) }
        chipScroll = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false; addView(chipRow) }
        browseView.addView(chipScroll, LinearLayout.LayoutParams(-1, -2))

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }

        // colonna sinistra: anteprima (quando c'è) sopra le categorie
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        previewBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(0, 0, 0, dp(8)) }
        // Segnaposto nero: il video vero (unico) viene posizionato sopra di lui.
        pFrame = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        pFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> if (videoPreview && mode == 1) placeVideo() }
        previewBox.addView(pFrame, LinearLayout.LayoutParams(dp(340), dp(190)))
        pTitle = TextView(this).apply { textSize = tsz(16f); typeface = medium(); setTextColor(th.text); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(4), dp(6), 0, 0) }
        pEpg = TextView(this).apply { textSize = tsz(14f); setTextColor(th.dim); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(4), 0, 0, 0) }
        previewBox.addView(pTitle)
        previewBox.addView(pEpg)
        previewBox.addView(TextView(this).apply { text = "OK di nuovo = schermo intero"; textSize = tsz(13f); setTextColor(th.accent); setPadding(dp(4), dp(2), 0, 0) })
        left.addView(previewBox, LinearLayout.LayoutParams(-2, -2))
        catList = ListView(this).apply { divider = null; setSelector(round(th.accent.withAlpha(0x55), dp(12).toFloat(), th.accent, dp(2))); isFocusable = false; visibility = View.GONE }
        left.addView(catList, LinearLayout.LayoutParams(0, 0))
        body.addView(left, LinearLayout.LayoutParams(-2, -1).apply { setMargins(0, 0, dp(16), 0) })

        itemList = GridView(this).apply {
            setSelector(round(th.accent.withAlpha(0x33), dp(14).toFloat(), th.accent, dp(3)))
            isFocusable = true
            setPadding(dp(6), dp(6), dp(6), dp(6))
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(8)
            verticalSpacing = dp(8)
            clipToPadding = false
        }
        body.addView(itemList, LinearLayout.LayoutParams(0, -1, 1f))
        browseView.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))

        catList.setOnItemClickListener { _, _, pos, _ -> openCat(cats[pos]) }
        itemList.setOnItemClickListener { _, _, pos, _ -> openItem(pos) }
        itemList.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: android.widget.AdapterView<*>?, v: View?, pos: Int, id: Long) { heroSelect(pos) }
            override fun onNothingSelected(p: android.widget.AdapterView<*>?) {}
        }
        itemList.setOnItemLongClickListener { _, _, pos, _ ->
            items.getOrNull(pos)?.let { toggleFav(it); (itemList.adapter as? BaseAdapter)?.notifyDataSetChanged() }
            true
        }
        root.addView(browseView, FrameLayout.LayoutParams(-1, -1))
        browseView.visibility = View.GONE
    }

    // ---------- impostazioni ----------

    private fun buildSettings() {
        settingsView = ScrollView(this).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(th.bg, th.bg2)); visibility = View.GONE; isFillViewport = true }
        root.addView(settingsView, FrameLayout.LayoutParams(-1, -1))
    }

    private fun showSettings() {
        mode = 3
        aspect.visibility = View.GONE
        browseView.visibility = View.GONE
        loginView.visibility = View.GONE
        settingsView.visibility = View.VISIBLE
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(maxOf(dp(120), safeX), maxOf(dp(24), safeY), maxOf(dp(120), safeX), maxOf(dp(24), safeY)) }
        col.addView(TextView(this).apply { text = "⚙ Impostazioni"; textSize = tsz(30f); typeface = bold(); setTextColor(th.text); setPadding(0, 0, 0, dp(6)) })
        col.addView(TextView(this).apply { text = "Premi OK su una voce per cambiare valore. Indietro per tornare."; textSize = tsz(15f); setTextColor(th.dim); setPadding(0, 0, 0, dp(14)) })
        val lp = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(5), 0, dp(5)) }
        var first: View? = null
        for (o in options) {
            val cur = store.int(o.key, o.def).coerceIn(0, o.values.size - 1)
            val holder = arrayOfNulls<TextView>(1)
            val b = button("${o.label}:  ${o.values[cur]}") {
                val nv = (store.int(o.key, o.def) + 1) % o.values.size
                store.setInt(o.key, nv)
                holder[0]?.text = "${o.label}:  ${o.values[nv]}"    // aggiorna solo questa riga, senza ricaricare
                if (o.key in needsReload) settingsDirty = true
            }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
            holder[0] = b
            col.addView(b, lp)
            if (first == null) first = b
        }
        col.addView(button("🛡 VPN gratuita (Proton VPN / WARP)") { openVpn() }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, lp)
        col.addView(button("🔄 Controlla aggiornamenti") { checkUpdate(true) }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, lp)
        col.addView(button("⎋ Cambia account / Esci") {
            player.stop(); previewItem = null
            store.clear(); keepXt = null; xt = null
            etPass.setText("")
            settingsView.visibility = View.GONE
            showLogin("")
        }.apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }, lp)
        col.addView(TextView(this).apply {
            val v = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (_: Exception) { "" }
            text = "Extra TV $v"; textSize = tsz(14f); setTextColor(th.dim); setPadding(0, dp(14), 0, 0)
        })
        settingsView.removeAllViews()
        settingsView.addView(col)
        first?.requestFocus()
    }

    /** Apre una VPN gratuita già installata (Proton VPN, poi Cloudflare WARP); se non c'è, apre il suo negozio o le impostazioni VPN di Android. */
    private fun openVpn() {
        val apps = listOf("ch.protonvpn.android", "com.cloudflare.onedotonedotonedotone")
        for (pkg in apps) {
            val i = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) { try { startActivity(i); return } catch (_: Exception) {} }
        }
        val tries = listOf(
            Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=ch.protonvpn.android")),
            Intent(android.provider.Settings.ACTION_VPN_SETTINGS)
        )
        for (i in tries) { try { startActivity(i); flash("Installa Proton VPN (gratis), poi riapri da qui"); return } catch (_: Exception) {} }
        flash("Nessuna VPN trovata: installa Proton VPN dal Play Store o con Downloader")
    }

    /** Servizi noti (Sky, DAZN…): nelle categorie vengono prima, poi i generi. */
    private val serviceWords = listOf("sky", "dazn", "netflix", "prime", "amazon", "disney", "now", "infinity", "mediaset", "paramount", "apple", "hbo", "discovery", "eurosport", "raiplay", "rai", "la7", "tim", "mubi", "rakuten", "pluto", "sportitalia", "canal")
    private fun serviceRank(name: String): Int {
        val n = name.lowercase()
        return serviceWords.indexOfFirst { Regex("\\b" + Regex.escape(it) + "\\b").containsMatchIn(n) }
    }

    /** Impostazioni che cambiano l'aspetto dell'interfaccia: si applicano quando chiudi la pagina. */
    private val needsReload = setOf("theme", "hero", "adult", "scale", "view_vod", "thumb", "ovcolor", "ovalpha", "lang")
    private var settingsDirty = false

    private fun closeSettings() {
        if (settingsDirty) {
            settingsDirty = false
            keepXt = xt
            recreate()
            return
        }
        settingsView.visibility = View.GONE
        mode = 1
        browseView.visibility = View.VISIBLE
        if (previewItem != null) showVideo(true)
        itemList.requestFocus()
    }

    /** Toglie i file in cache più vecchi di una settimana. */
    private fun cleanCaches() {
        val old = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
        Xtream.cacheDir?.listFiles()?.forEach { if (it.lastModified() < old) it.delete() }
    }

    // ---------- controlli del player ----------

    private fun ctl(text: String, onClick: () -> Unit) = button(text) { onClick(); armHide() }.apply {
        textSize = tsz(18f)
        setPadding(dp(14), dp(8), dp(14), dp(8))
    }

    private fun buildOverlay() {
        overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val base = intArrayOf(0x000000, 0x0F1B3D, 0x2A2A2E, 0x2B1245)[opt("ovcolor").coerceIn(0, 3)]
            val alpha = (opt("ovalpha").coerceIn(0, 10) * 255 / 10)
            setBackgroundColor((alpha shl 24) or base)
            setPadding(maxOf(dp(40), safeX), dp(18), maxOf(dp(40), safeX), maxOf(dp(18), safeY))
            visibility = View.GONE
        }
        // Ombra sul testo: resta leggibile anche con lo sfondo molto trasparente.
        ovTitle = TextView(this).apply { textSize = tsz(24f); setTextColor(Color.WHITE); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
        ovEpg = TextView(this).apply { textSize = tsz(17f); setTextColor(0xFFCBD5E1.toInt()); setPadding(0, dp(2), 0, 0); setShadowLayer(6f, 0f, 0f, Color.BLACK) }
        ovBar = Bar(this)
        ovTime = TextView(this).apply { textSize = tsz(16f); setTextColor(Color.WHITE); gravity = Gravity.END; setShadowLayer(6f, 0f, 0f, Color.BLACK) }
        overlay.addView(ovTitle)
        overlay.addView(ovEpg)
        overlay.addView(ovBar, LinearLayout.LayoutParams(-1, dp(26)).apply { setMargins(0, dp(10), 0, 0) })
        overlay.addView(ovTime)

        val gap = LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, dp(6), dp(8), 0) }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL }
        val b30m = ctlSeek("⏪ 30", -30000)
        val b10m = ctlSeek("⏪ 10", -10000)
        btnPlay = ctl("⏸") { togglePause() }
        val b10p = ctlSeek("10 ⏩", 10000)
        val b30p = ctlSeek("30 ⏩", 30000)
        val b2m = ctlSeek("−2 min", -120000)
        val b2p = ctlSeek("+2 min", 120000)
        seekBtns = listOf(b10m, b10p)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE }
        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.GONE }
        extraSeek = listOf(b2m, b30m, b30p, b2p)
        row1.addView(ctl("⏮") { step(-1) }, gap)
        row1.addView(b10m, gap)
        row1.addView(btnPlay, gap)
        row1.addView(b10p, gap)
        row1.addView(ctl("⏭") { step(1) }, gap)
        row1.addView(ctl("⚙ Altro") {
            val open = row2.visibility != View.VISIBLE
            row2.visibility = if (open) View.VISIBLE else View.GONE
            row3.visibility = row2.visibility
        }, gap)
        overlay.addView(row1)
        extraSeek.forEach { row2.addView(it, gap) }
        overlay.addView(row2)

        btnFav = ctl("☆ Preferito") { playing.getOrNull(idx)?.let { toggleFav(it); refreshOverlay() } }
        btnSpeed = ctl("⚡ 1×") { chooseSpeed() }
        btnFormat = ctl("🖼 Adatta") { cycleFit() }
        row3.addView(ctl("🔊 Audio") { chooseTrack(C.TRACK_TYPE_AUDIO) }, gap)
        row3.addView(ctl("💬 Sottotitoli") { chooseTrack(C.TRACK_TYPE_TEXT) }, gap)
        row3.addView(btnSpeed, gap)
        row3.addView(btnFormat, gap)
        row3.addView(ctl("⏲ Timer") { chooseSleep() }, gap)
        row3.addView(btnFav, gap)
        row3.addView(ctl("🕘 Precedente") { backToPrev() }, gap)
        overlay.addView(row3)
        root.addView(overlay, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
    }

    private fun localIp(): String {
        try {
            for (ni in NetworkInterface.getNetworkInterfaces()) for (a in ni.inetAddresses)
                if (!a.isLoopbackAddress && a is Inet4Address && a.isSiteLocalAddress) return a.hostAddress ?: ""
        } catch (_: Exception) { }
        return "?"
    }

    private fun flash(msg: String) {
        ui.post {
            toast.text = msg; toast.visibility = View.VISIBLE
            ui.removeCallbacks(hideToast); ui.postDelayed(hideToast, 3000)
        }
    }

    private val hideToast = Runnable { toast.visibility = View.GONE }

    // ---------- accesso ----------

    private fun showLogin(msg: String) {
        mode = 0
        hideVideo()
        previewBox.visibility = View.GONE
        browseView.visibility = View.GONE
        settingsView.visibility = View.GONE
        loginView.visibility = View.VISIBLE
        loginMsg.text = msg
        etServer.requestFocus()
    }

    private fun doLogin() {
        var srv = etServer.text.toString().trim()
        var usr = etUser.text.toString().trim()
        var pwd = etPass.text.toString()
        Xtream.fromLink(srv)?.let { (s, u, p) -> srv = s; usr = u; pwd = p }
        if (srv.isBlank() || usr.isBlank()) { loginMsg.text = "Servono indirizzo e nome utente"; return }
        loginMsg.setTextColor(th.accent); loginMsg.text = "Accesso in corso…"
        thread {
            val x = try { Xtream(srv, usr, pwd) } catch (_: Exception) { null }
            val err = if (x == null) "Indirizzo del server non valido" else x.login()
            ui.post {
                loginMsg.setTextColor(0xFFF87171.toInt())
                if (err != null || x == null) { showLogin(err ?: ""); etServer.setText(srv); etUser.setText(usr) }
                else {
                    x.adult = opt("adult") == 1
                    xt = x; keepXt = x
                    store.server = x.base; store.user = usr; store.pass = pwd
                    catCache.clear(); allCache.clear(); catItemsCache.clear(); cacheStamp = System.currentTimeMillis()
                    showBrowse(true)
                    // Prepara in anticipo le categorie, così le schede si aprono subito.
                    thread { try { x.cats(VOD); x.cats(SERIE); x.cats(LIVE) } catch (_: Exception) { } }
                }
            }
        }
    }

    // ---------- elenco ----------

    /** Controlla su GitHub se c'è una versione più nuova e, se l'utente vuole, la scarica e la installa. */
    private fun checkUpdate(manual: Boolean = false) {
        if (UPDATE_REPO.isBlank()) return
        if (manual) flash("Controllo gli aggiornamenti…")
        thread {
            try {
                val c = java.net.URL("https://api.github.com/repos/$UPDATE_REPO/releases/latest").openConnection() as java.net.HttpURLConnection
                c.setRequestProperty("User-Agent", "TVLista")
                c.connectTimeout = 8000; c.readTimeout = 8000
                val j = org.json.JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val v = j.optString("tag_name").filter { it.isDigit() }.toIntOrNull() ?: return@thread
                val now = packageManager.getPackageInfo(packageName, 0).let { if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode }
                val assets = j.optJSONArray("assets") ?: return@thread
                var url = ""
                for (i in 0 until assets.length()) { val a = assets.getJSONObject(i); if (a.optString("name").endsWith(".apk")) url = a.optString("browser_download_url") }
                if (manual && !(v > now && url.isNotEmpty())) { flash("✅ Sei aggiornato"); return@thread }
                if (v > now && (manual || v != askedUpdate) && url.isNotEmpty()) ui.post {
                    if (mode == 1 || manual) { askedUpdate = v; AlertDialog.Builder(this).setTitle("Aggiornamento disponibile")
                        .setMessage("È uscita una versione più nuova di Extra TV. Vuoi installarla ora?")
                        .setPositiveButton("Installa") { _, _ -> downloadUpdate(url) }
                        .setNegativeButton("Più tardi", null).show() }
                }
            } catch (_: Exception) { if (manual) flash("Non riesco a controllare: rete assente?") }
        }
    }

    private fun downloadUpdate(url: String) {
        flash("Scarico l'aggiornamento…")
        thread {
            try {
                val f = java.io.File(cacheDir, "tvlista-update.apk")
                var u = url
                var c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                var n = 0
                while (c.responseCode in 300..399 && n++ < 5) {
                    u = java.net.URL(java.net.URL(u), c.getHeaderField("Location")).toString()
                    c = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                }
                c.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                ui.post {
                    val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fp", f)
                    startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
                        setDataAndType(uri, "application/vnd.android.package-archive")
                        addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    })
                }
            } catch (_: Exception) { flash("Aggiornamento non riuscito") }
        }
    }

    private fun versionNow(): Int = packageManager.getPackageInfo(packageName, 0).let {
        if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode.toInt() else @Suppress("DEPRECATION") it.versionCode
    }

    /** Popup con le novità, una volta sola dopo ogni aggiornamento (resta finché non si preme OK). */
    private fun showNews() {
        val now = versionNow()
        val testo = Novita.dopo(store.int("seen", 0))
        if (testo.isEmpty() || newsOpen) return
        newsOpen = true
        AlertDialog.Builder(this).setTitle("🆕 Novità di questo aggiornamento")
            .setMessage(testo)
            .setPositiveButton("OK") { _, _ -> store.setInt("seen", now) }
            .setOnDismissListener { newsOpen = false }
            .show()
    }

    private var newsOpen = false

    private fun showBrowse(checkUpd: Boolean) {
        if (checkUpd) { checkUpdate(); showNews() }
        mode = 1
        loginView.visibility = View.GONE
        settingsView.visibility = View.GONE
        browseView.visibility = View.VISIBLE
        selectTab(tab)
    }

    private fun selectTab(t: Int) {
        tab = t; curCat = null
        if (::searchBox.isInitialized) searchBox.hint = "🔎 Cerca ovunque"
        backItems = null
        tabViews.forEachIndexed { i, v -> v.isSelected = i == t }
        items = emptyList(); setupGrid(); itemList.adapter = ItemAdapter(items)
        title.text = "Carico le categorie…"
        val cached = catCache[t]
        if (cached != null) { showCats(cached); return }
        val x = xt ?: return
        thread {
            try {
                val c = x.cats(t)
                ui.post { catCache[t] = c; if (tab == t) showCats(c) }
            } catch (_: Exception) { ui.post { title.text = "Impossibile caricare le categorie" } }
        }
    }

    private fun showCats(c: List<Cat>) {
        val (svc, gen) = c.partition { serviceRank(it.name) >= 0 }
        val services = svc.sortedBy { serviceRank(it.name) }   // sortedBy è stabile: l'ordine interno resta
        cats = listOf(Cat("__fav", "⭐ Preferiti")) + services + if (tab == VOD) Attori.addTo(gen) else gen
        catList.adapter = CatAdapter(cats)
        chipRow.removeAllViews()
        var firstChip: View? = null
        fun label(t: String) {
            chipRow.addView(TextView(this).apply {
                text = t; textSize = tsz(13f); typeface = bold(); setTextColor(th.accent); setSingleLine()
                setPadding(dp(10), 0, dp(10), 0); gravity = Gravity.CENTER_VERTICAL
            }, LinearLayout.LayoutParams(-2, -1))
        }
        cats.forEachIndexed { idx, cat ->
            if (idx == 1 && services.isNotEmpty()) label("SERVIZI")
            if (idx == 1 + services.size && gen.isNotEmpty()) label("GENERI")
            val chip = TextView(this).apply {
                text = cat.name; textSize = tsz(16f); typeface = medium(); setSingleLine(); maxWidth = dp(260)
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(th.dim); setPadding(dp(18), dp(8), dp(18), dp(8))
                background = focusBg(th.surface.withAlpha(0x99), th.accent, dp(20).toFloat(), th.accent.withAlpha(0x66))
                isFocusable = true; isClickable = true
                setOnClickListener {
                    for (i in 0 until chipRow.childCount) chipRow.getChildAt(i).isSelected = false
                    isSelected = true
                    openCat(cat)
                }
                setOnFocusChangeListener { v, f ->
                    (v as TextView).setTextColor(if (f) th.onAccent else if (v.isSelected) th.text else th.dim)
                    v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(120).start()
                }
            }
            if (firstChip == null) firstChip = chip
            chipRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { setMargins(0, 0, dp(8), 0) })
        }
        title.text = "Scegli una categoria  ·  ${cats.size - 1}"
        firstChip?.requestFocus()
    }
    /** Elenco di una categoria; per quelle aggiunte dall'app si filtrano poche categorie del fornitore. */
    private fun catItems(x: Xtream, t: Int, c: Cat): List<Item> =
        if (Attori.isVirtual(c)) Attori.pick(c, x.cats(t).filter { it.name in Attori.sources }.flatMap { x.items(t, it.id) })
        else x.items(t, c.id)

    private fun openCat(c: Cat) {
        val x = xt ?: return
        backItems = null; curCat = if (c.id == "__fav") null else c
        searchBox.hint = if (curCat != null) "🔎 Cerca in ${c.name}" else "🔎 Cerca ovunque"
        if (c.id == "__fav") { showItems(store.favs(tab), "⭐ Preferiti"); return }
        title.text = "Carico “${c.name}”…"
        val t = tab
        thread {
            try {
                val l = catItems(x, t, c)
                ui.post { if (tab == t) showItems(l, c.name) }
            } catch (_: Exception) { ui.post { title.text = "Impossibile caricare ${c.name}" } }
        }
    }

    private fun gridCols(): Int {
        val view = opt("view_vod")
        if (view == 0) return 1
        return intArrayOf(8, 6, 4)[opt("thumb").coerceIn(0, 2)]
    }

    private fun setupGrid() {
        itemList.numColumns = gridCols()
        val g = gridCols() > 1
        itemList.horizontalSpacing = if (g) dp(8) else 0
        itemList.verticalSpacing = if (g) dp(10) else 0
    }

    private fun showItems(l: List<Item>, name: String, focus: Boolean = true) {
        items = l; itemsTitle = name
        setupGrid()
        itemList.adapter = ItemAdapter(l)
        title.text = "$name  ·  ${l.size}" + if (l.isNotEmpty()) "   (tieni premuto OK = ⭐)" else ""
        itemList.setSelection(0)
        if (l.isNotEmpty() && focus) itemList.requestFocus()
    }

    private fun toggleFav(i: Item) {
        if (i.kind == EP) { flash("Gli episodi non si possono aggiungere ai preferiti"); return }
        val on = store.toggleFav(i)
        favKeys = store.favKeys()
        flash(if (on) "⭐ Aggiunto ai preferiti" else "Tolto dai preferiti")
    }

    private fun isFav(i: Item) = "${i.kind}:${i.id}" in favKeys

    private fun openItem(pos: Int) {
        val it = items.getOrNull(pos) ?: return
        if (it.kind == SERIE) {
            val x = xt ?: return
            title.text = "Carico gli episodi…"
            thread {
                try {
                    val eps = x.episodes(it.id)
                    ui.post {
                        backItems = items; backTitle = itemsTitle
                        showItems(eps, it.name)
                    }
                } catch (_: Exception) { ui.post { title.text = "Episodi non disponibili" } }
            }
        } else if (it.kind == LIVE && opt("preview") == 1) {
            val pv = previewItem
            if (pv != null && pv.id == it.id && player.playbackState != Player.STATE_IDLE) goFullscreen()
            else startPreview(items, pos)
        } else play(items, pos)
    }

    /** Ricerca mentre scrivi, su diretta, film e serie insieme. La tastiera resta aperta. */
    private fun search(q: String) {
        val x = xt ?: return
        val seq = ++searchSeq
        if (q.length < 2 && durMode == 0) {
            if (itemsTitle.startsWith("Risultati")) { val c = curCat; if (c != null) openCat(c) else selectTab(tab) }
            return
        }
        backItems = null
        val cat = curCat
        val scope = if (cat != null) "in “${cat.name}”" else "ovunque"
        title.text = "Cerco “$q” $scope…"
        val t0 = tab
        val dm = durMode
        thread {
            try {
                // Dentro una categoria si cerca solo lì; altrimenti su diretta, film e serie insieme.
                val pools: List<List<Item>> = if (cat != null) {
                    listOf(catItemsCache["$t0:${cat.id}"] ?: catItems(x, t0, cat).also { catItemsCache["$t0:${cat.id}"] = it })
                } else listOf(LIVE, VOD, SERIE).map { t -> allCache[t] ?: x.items(t, null).also { allCache[t] = it } }
                var res = ArrayList<Item>()
                for (all in pools) {
                    res += all.filter { q.length < 2 || it.name.contains(q, ignoreCase = true) }.take(if (dm == 0) 150 else 400)
                    if (seq != searchSeq) return@thread
                }
                if (dm != 0) {
                    // La durata non è nell'elenco: la chiedo al server film per film (solo sui film trovati), 6 alla volta.
                    val films = res.filter { it.kind == VOD }.take(300)
                    val ok = java.util.Collections.synchronizedList(ArrayList<Item>())
                    var done = 0
                    val pool = java.util.concurrent.Executors.newFixedThreadPool(6)
                    for (f in films) pool.execute {
                        if (seq == searchSeq) {
                            val m = x.vodMinutes(f.id)
                            if (m != null && (dm == 1 && m <= 90 || dm == 2 && m in 91..120 || dm == 3 && m > 120)) ok.add(f)
                        }
                        val n = synchronized(ok) { ++done }
                        if (n % 10 == 0) ui.post { if (seq == searchSeq) title.text = "Cerco ${durNames[dm].drop(2)}… $n/${films.size}" }
                    }
                    pool.shutdown(); pool.awaitTermination(3, java.util.concurrent.TimeUnit.MINUTES)
                    if (seq != searchSeq) return@thread
                    val order = films.withIndex().associate { it.value.id to it.index }
                    res = ArrayList(ok.sortedBy { order[it.id] ?: 0 })
                }
                val label = "Risultati" + (if (q.length >= 2) " per “$q”" else "") + (if (dm != 0) " · ${durNames[dm].drop(2)}" else "") + (if (cat != null) " · ${cat.name}" else "")
                ui.post { if (seq == searchSeq) showItems(res, label, false) }
            } catch (_: Throwable) { ui.post { if (seq == searchSeq) title.text = "Ricerca non riuscita" } }
        }
    }

    private inner class CatAdapter(val l: List<Cat>) : BaseAdapter() {
        override fun getCount() = l.size
        override fun getItem(p: Int) = l[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, v: View?, parent: ViewGroup): View {
            val t = (v as? TextView) ?: TextView(this@MainActivity).apply {
                textSize = tsz(18f); typeface = medium(); setTextColor(th.text); setPadding(dp(14), dp(11), dp(14), dp(11)); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            }
            t.text = l[p].name
            return t
        }
    }

    private inner class ItemAdapter(val l: List<Item>) : BaseAdapter() {
        override fun getCount() = l.size
        override fun getItem(p: Int) = l[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, v: View?, parent: ViewGroup): View {
            val cols = gridCols()
            val it = l[p]
            val seen = it.kind != LIVE && store.pos(it) > 30000
            val label = (if (isFav(it)) "⭐ " else "") + (if (seen) "▶ " else "") + it.name
            return if (cols == 1) listRow(v, it, label) else cell(v, it, label, cols)
        }

        private fun listRow(v: View?, it: Item, label: String): View {
            val row = (v as? LinearLayout)?.takeIf { it.tag == "row" } ?: LinearLayout(this@MainActivity).apply {
                tag = "row"
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), dp(5), dp(10), dp(5))
                addView(ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.FIT_CENTER; roundCorners(dp(8).toFloat()) }, LinearLayout.LayoutParams(dp(50), dp(50)))
                addView(TextView(this@MainActivity).apply {
                    textSize = tsz(18f); setTextColor(th.text); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(dp(14), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
            }
            (row.getChildAt(1) as TextView).text = label
            val iv = row.getChildAt(0) as ImageView
            Images.show(iv, it.icon, th.surface)
            return row
        }

        private fun cell(v: View?, it: Item, label: String, cols: Int): View {
            val c = (v as? LinearLayout)?.takeIf { it.tag == "cell" } ?: LinearLayout(this@MainActivity).apply {
                tag = "cell"
                orientation = LinearLayout.VERTICAL
                setPadding(dp(4), dp(4), dp(4), dp(4))
                addView(ImageView(this@MainActivity).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(th.surface); roundCorners(dp(12).toFloat()) })
                addView(TextView(this@MainActivity).apply {
                    textSize = tsz(14f); setTextColor(th.text); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER_HORIZONTAL; setPadding(0, dp(4), 0, 0)
                })
            }
            val total = if (itemList.width > 0) itemList.width else dp(700)
            val cw = ((total - dp(8) * (cols - 1)) / cols) - dp(8)
            val ih = when (it.kind) { LIVE -> (cw * 0.62f).toInt(); EP -> (cw * 0.56f).toInt(); else -> (cw * 1.45f).toInt() }
            val iv = c.getChildAt(0) as ImageView
            iv.layoutParams = LinearLayout.LayoutParams(cw, ih)
            iv.scaleType = if (it.kind == LIVE) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
            (c.getChildAt(1) as TextView).text = label
            Images.show(iv, it.icon, th.surface)
            return c
        }
    }

    private var heroPending: Runnable? = null

    /** Aggiorna il pannello in alto con locandina, anno/voto e trama dell'elemento selezionato. */
    private fun heroSelect(pos: Int) {
        val it = items.getOrNull(pos)
        if (it == null || opt("hero") == 0 || it.kind == LIVE) { hero.visibility = View.GONE; return }
        hero.visibility = View.VISIBLE
        heroTitle.text = it.name
        heroMeta.text = listOf(it.year, if (it.rating.isNotBlank() && it.rating != "0") "★ ${it.rating}" else "").filter { s -> s.isNotBlank() }.joinToString("   ")
        heroPlot.text = it.plot
        val key = "${it.kind}:${it.id}"
        heroFor = key
        fun fill(bd: String, plot: String) {
            if (heroFor != key) return
            if (plot.isNotBlank()) heroPlot.text = plot
            Images.show(heroImg, bd.ifBlank { it.backdrop.ifBlank { it.icon } }, th.surface)
        }
        fill("", "")
        heroPending?.let { r -> ui.removeCallbacks(r) }
        if (it.kind == VOD && it.plot.isBlank()) {
            val r = Runnable {
                thread {
                    val info = infoCache.getOrPut(key) { try { xt?.vodInfo(it.id) } catch (_: Exception) { null } }
                    if (info != null) ui.post { fill(info.backdrop, info.plot); if (heroMeta.text.isBlank()) heroMeta.text = info.meta }
                }
            }
            heroPending = r
            ui.postDelayed(r, 450)
        }
    }

    // ---------- riproduzione ----------

    private fun startUrl(url: String, startMs: Long = 0L) {
        if (url.contains(".m3u8")) {
            // Per le dirette: avvio più rapido senza scaricare prima tutti i segmenti.
            val src = androidx.media3.exoplayer.hls.HlsMediaSource.Factory(http).setAllowChunklessPreparation(true).createMediaSource(MediaItem.fromUri(url))
            player.setMediaSource(src, startMs)
        } else player.setMediaItem(MediaItem.fromUri(url), startMs)
        player.prepare()
        player.playWhenReady = true
    }

    /** Un solo video: piccolo sopra il segnaposto dell'anteprima, oppure a schermo intero. */
    private fun placeVideo() {
        if (pFrame.width <= 0 || pFrame.height <= 0) return
        val a = IntArray(2); val r = IntArray(2)
        pFrame.getLocationInWindow(a); root.getLocationInWindow(r)
        aspect.layoutParams = FrameLayout.LayoutParams(pFrame.width, pFrame.height, Gravity.TOP or Gravity.START).apply {
            leftMargin = a[0] - r[0]; topMargin = a[1] - r[1]
        }
        aspect.visibility = View.VISIBLE
    }

    private fun showVideo(preview: Boolean) {
        videoPreview = preview
        if (preview) { aspect.visibility = View.GONE; placeVideo() }
        else {
            aspect.layoutParams = FrameLayout.LayoutParams(-1, -1, Gravity.CENTER)
            aspect.visibility = View.VISIBLE
        }
    }

    private fun hideVideo() { videoPreview = false; aspect.visibility = View.GONE }

    /** Anteprima in piccolo nella pagina di scelta. */
    private fun startPreview(l: List<Item>, i: Int) {
        val x = xt ?: return
        val it = l.getOrNull(i) ?: return
        playing = l; idx = i; triedTs = false
        previewItem = it
        subs.setCues(emptyList())
        player.playbackParameters = PlaybackParameters(1f)
        previewBox.visibility = View.VISIBLE
        showVideo(true)
        pTitle.text = it.name; pEpg.text = "⏳ Carico…"; previewEpg = ""
        epgText = emptyList(); epgAt = 0
        startUrl(x.url(it))
        thread {
            val e = x.epg(it.id)
            ui.post { if (previewItem === it) { previewEpg = e.firstOrNull() ?: ""; if (player.playbackState == Player.STATE_READY) pEpg.text = previewEpg } }
        }
    }

    private fun stopPreview() {
        previewItem = null
        player.stop()
        hideVideo()
        previewBox.visibility = View.GONE
    }

    private fun goFullscreen() {
        mode = 2
        browseView.visibility = View.GONE
        showVideo(false)
        player.playbackParameters = PlaybackParameters(speeds[speedIdx])
        root.requestFocus()
        showOverlay(false)
    }

    private fun play(l: List<Item>, i: Int) {
        val x = xt ?: return
        if (i !in l.indices) return
        if (idx in playing.indices && playing === l && idx != i) prevIdx = idx
        saveProgress()
        playing = l; idx = i; triedTs = false
        pendingSeek = -1; ui.removeCallbacks(seekRun)
        val it = l[i]
        previewItem = null
        previewBox.visibility = View.GONE
        mode = 2
        browseView.visibility = View.GONE
        root.requestFocus()
        subs.setCues(emptyList())
        showVideo(false)
        player.playbackParameters = PlaybackParameters(speeds[speedIdx])
        wait.text = "⏳ Carico…"; wait.visibility = View.VISIBLE
        var start = 0L
        if (it.kind != LIVE) {
            val p = if (opt("resume") == 1) store.pos(it) else 0L
            if (p > 30000) { start = p - 3000; flash("Riprendo da ${fmt(p)}") } else flash(it.name)
        } else flash(it.name)
        epgText = emptyList(); epgAt = 0
        startUrl(x.url(it), start)
        showOverlay(false)
    }

    private fun step(d: Int) {
        if (playing.isEmpty()) return
        play(playing, (idx + d + playing.size) % playing.size)
    }

    private fun backToPrev() {
        if (prevIdx in playing.indices) play(playing, prevIdx) else flash("Nessun elemento precedente")
    }

    private fun saveProgress() {
        val it = playing.getOrNull(idx) ?: return
        if (it.kind == LIVE) return
        val d = player.duration
        val p = player.currentPosition
        if (d > 0 && p > 30000) store.setPos(it, if (p > d - 60000) 0 else p)
    }

    private fun stopPlayback() {
        saveProgress()
        hideOverlay()
        wait.visibility = View.GONE
        subs.setCues(emptyList())
        ui.removeCallbacks(sleepRun)
        val cur = playing.getOrNull(idx)
        mode = 1
        browseView.visibility = View.VISIBLE
        if (cur != null && cur.kind == LIVE && opt("preview") == 1) {
            // torna all'anteprima in piccolo
            previewItem = cur
            player.playbackParameters = PlaybackParameters(1f)
            previewBox.visibility = View.VISIBLE
            showVideo(true)
            pTitle.text = cur.name
        } else {
            player.stop()
            previewItem = null
            hideVideo()
            previewBox.visibility = View.GONE
        }
        (itemList.adapter as? BaseAdapter)?.notifyDataSetChanged()
        itemList.requestFocus()
        if (idx in items.indices) itemList.setSelection(idx)
    }

    private fun togglePause() {
        if (player.playWhenReady) player.pause() else player.play()
        refreshOverlay()
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    private fun seekable() = player.duration.let { it > 0 && it != C.TIME_UNSET }

    // Salti accumulati: tenendo premuto si sommano i 10 secondi e il vero spostamento
    // avviene una sola volta, a tasto rilasciato. Così non si inondano le richieste al server.
    private var pendingSeek = -1L
    private var held = false
    private val seekRun = Runnable { if (pendingSeek >= 0) { player.seekTo(pendingSeek); pendingSeek = -1 } }

    private fun seek(delta: Long) {
        val d = player.duration
        if (d <= 0 || d == C.TIME_UNSET) return
        val base = if (pendingSeek >= 0) pendingSeek else player.currentPosition
        pendingSeek = (base + delta).coerceIn(0, d - 1000)
        ui.removeCallbacks(seekRun)
        ui.postDelayed(seekRun, 400)
        refreshOverlay()
    }

    /** Pulsante di salto: tenendo premuto OK continua a saltare. */
    private fun ctlSeek(text: String, delta: Long) = ctl(text) { if (!held) seek(delta) }.apply {
        setOnKeyListener { _, k, ev ->
            if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) {
                if (ev.action == KeyEvent.ACTION_DOWN && ev.repeatCount > 0) { held = true; seek(delta); armHide(); true }
                else if (ev.action == KeyEvent.ACTION_UP && held) { held = false; true }
                else false
            } else false
        }
    }

    /** "Rete 3,2 Mbit/s · buffer 8 s": serve a capire se il rallentamento viene dalla connessione. */
    private fun netInfo(): String {
        val mbit = meter.bitrateEstimate / 1_000_000.0
        val buf = player.totalBufferedDuration / 1000
        return "rete %.1f Mbit/s · buffer %d s".format(Locale.ITALY, mbit, buf)
    }

    // ---------- controlli sullo schermo ----------

    private val hideOv = Runnable { hideOverlay() }

    private fun armHide() {
        ui.removeCallbacks(hideOv)
        ui.postDelayed(hideOv, intArrayOf(4000, 7000, 12000)[opt("ctl").coerceIn(0, 2)].toLong())
    }

    private fun showOverlay(active: Boolean) {
        refreshOverlay()
        overlay.visibility = View.VISIBLE
        armHide()
        if (active) btnPlay.requestFocus()
    }

    private fun hideOverlay() {
        ui.removeCallbacks(hideOv)
        overlay.visibility = View.GONE
        if (mode == 2) root.requestFocus()
    }

    private fun refreshOverlay() {
        val cur = playing.getOrNull(idx) ?: return
        val live = cur.kind == LIVE
        ovTitle.text = cur.name
        btnPlay.text = if (player.playWhenReady) "⏸" else "▶"
        // Sulle dirette i salti e la barra compaiono se il flusso permette di tornare indietro.
        val dur = player.duration
        val seekable = dur > 0 && dur != C.TIME_UNSET
        val showSeek = if (live) seekable else true
        (seekBtns + extraSeek).forEach { it.visibility = if (showSeek) View.VISIBLE else View.GONE }
        btnSpeed.visibility = View.VISIBLE
        ovBar.visibility = if (showSeek) View.VISIBLE else View.GONE
        ovTime.visibility = if (showSeek) View.VISIBLE else View.GONE
        btnFav.text = if (isFav(cur)) "★ Preferito" else "☆ Preferito"
        btnFav.visibility = if (cur.kind == EP) View.GONE else View.VISIBLE
        btnSpeed.text = "⚡ " + (if (speeds[speedIdx] % 1f == 0f) speeds[speedIdx].toInt().toString() else speeds[speedIdx].toString()) + "×"
        btnFormat.text = "🖼 " + listOf("Adatta", "Riempi", "Zoom")[fitMode]
        if (live) {
            ovEpg.visibility = if (epgText.isEmpty()) View.GONE else View.VISIBLE
            ovEpg.text = epgText.joinToString("\n")
            if (System.currentTimeMillis() - epgAt > 120000) {
                epgAt = System.currentTimeMillis()
                val x = xt
                if (x != null) thread {
                    val e = x.epg(cur.id)
                    ui.post { if (playing.getOrNull(idx) === cur) { epgText = e; ovEpg.visibility = if (e.isEmpty()) View.GONE else View.VISIBLE; ovEpg.text = e.joinToString("\n") } }
                }
            }
        }
        if (showSeek) {
            if (!live) ovEpg.visibility = View.GONE
            val d = player.duration
            val pos = if (pendingSeek >= 0) pendingSeek else player.currentPosition
            if (d > 0 && d != C.TIME_UNSET) {
                ovBar.pos = (pos.toFloat() / d).coerceIn(0f, 1f)
                ovBar.buf = (player.bufferedPosition.toFloat() / d).coerceIn(0f, 1f)
                ovTime.text = "${fmt(pos)} / ${fmt(d)}   (−${fmt((d - pos).coerceAtLeast(0))})   ·   ${netInfo()}"
            } else ovTime.text = ""
            ovBar.invalidate()
        }
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (mode == 2) {
                if (wait.visibility == View.VISIBLE) wait.text = "⏳ Carico…  ${netInfo()}"
                if (overlay.visibility == View.VISIBLE) refreshOverlay()
                if (++tick % 20 == 0) saveProgress()
            }
            if (++updTick % 600 == 0 && mode == 1) checkUpdate()   // ogni 5 minuti
            ui.postDelayed(this, 500)
        }
    }
    private var updTick = 0

    private fun applyFit() {
        aspect.resizeMode = when (fitMode) {
            1 -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            2 -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
            else -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        }
    }

    private fun cycleFit() {
        fitMode = (fitMode + 1) % 3
        applyFit()
        refreshOverlay()
    }

    private fun chooseSpeed() {
        val names = speeds.map { "${if (it % 1f == 0f) it.toInt().toString() else it.toString()}×" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Velocità").setSingleChoiceItems(names, speedIdx) { d, w ->
            speedIdx = w
            player.playbackParameters = PlaybackParameters(speeds[w])
            d.dismiss(); refreshOverlay()
        }.setOnDismissListener { armHide() }.show()
    }

    private fun trackName(f: androidx.media3.common.Format, n: Int): String {
        val lang = f.language?.takeIf { it != "und" }?.let { Locale(it).getDisplayLanguage(Locale.ITALIAN).replaceFirstChar { c -> c.uppercase() } }
        val parts = ArrayList<String>()
        parts.add(f.label ?: lang ?: "Traccia $n")
        if (f.label != null && lang != null) parts.add(lang)
        if (f.channelCount > 0) parts.add(when (f.channelCount) { 1 -> "mono"; 2 -> "stereo"; 6 -> "5.1"; 8 -> "7.1"; else -> "${f.channelCount} canali" })
        return parts.joinToString(" · ")
    }

    private fun chooseTrack(type: Int) {
        val names = ArrayList<String>()
        val acts = ArrayList<() -> Unit>()
        var checked = -1
        val params = player.trackSelectionParameters
        if (type == C.TRACK_TYPE_TEXT) {
            names.add("Nessuno")
            acts.add { player.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(type, true).build() }
            if (params.disabledTrackTypes.contains(type) || player.currentTracks.groups.none { it.type == type && it.isSelected }) checked = 0
        }
        player.currentTracks.groups.filter { it.type == type }.forEach { g ->
            for (i in 0 until g.length) {
                if (!g.isTrackSupported(i)) continue
                if (g.isTrackSelected(i) && !params.disabledTrackTypes.contains(type)) checked = names.size
                names.add(trackName(g.getTrackFormat(i), names.size + 1))
                acts.add { player.trackSelectionParameters = params.buildUpon().setTrackTypeDisabled(type, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, i)).build() }
            }
        }
        if (names.isEmpty() || (type == C.TRACK_TYPE_TEXT && names.size == 1)) { flash(if (type == C.TRACK_TYPE_TEXT) "Nessun sottotitolo disponibile" else "Una sola traccia audio"); return }
        AlertDialog.Builder(this).setTitle(if (type == C.TRACK_TYPE_AUDIO) "Audio" else "Sottotitoli")
            .setSingleChoiceItems(names.toTypedArray(), checked) { d, w -> acts[w](); d.dismiss() }
            .setOnDismissListener { armHide(); root.requestFocus() }.show()
    }

    private val sleepRun = Runnable { player.pause(); flash("Timer scaduto"); stopPlayback(); stopPreview() }

    private fun chooseSleep() {
        val mins = intArrayOf(0, 15, 30, 45, 60, 90, 120)
        val names = mins.map { if (it == 0) "Spento" else "$it minuti" }.toTypedArray()
        AlertDialog.Builder(this).setTitle("Spegni da solo dopo…").setItems(names) { _, w ->
            ui.removeCallbacks(sleepRun)
            if (mins[w] > 0) { ui.postDelayed(sleepRun, mins[w] * 60000L); flash("Timer: ${mins[w]} minuti") } else flash("Timer spento")
        }.setOnDismissListener { armHide() }.show()
    }

    // ---------- tasti ----------

    override fun onKeyDown(k: Int, e: KeyEvent): Boolean {
        when (mode) {
            2 -> {
                val cur = playing.getOrNull(idx)
                val live = cur?.kind == LIVE
                if (overlay.visibility == View.VISIBLE && overlay.hasFocus()) {
                    armHide()
                    return if (k == KeyEvent.KEYCODE_BACK) { hideOverlay(); true } else super.onKeyDown(k, e)
                }
                return when (k) {
                    KeyEvent.KEYCODE_BACK -> { if (overlay.visibility == View.VISIBLE) hideOverlay() else stopPlayback(); true }
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { if (live) step(-1) else showOverlay(true); true }
                    KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (live) step(1) else showOverlay(true); true }
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> { if (!live || seekable()) { seek(-10000); showOverlay(false) } else showOverlay(true); true }
                    KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (!live || seekable()) { seek(10000); showOverlay(false) } else showOverlay(true); true }
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> { showOverlay(true); true }
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { togglePause(); showOverlay(false); true }
                    KeyEvent.KEYCODE_MEDIA_PLAY -> { player.play(); true }
                    KeyEvent.KEYCODE_MEDIA_PAUSE -> { player.pause(); true }
                    KeyEvent.KEYCODE_MEDIA_NEXT -> { step(1); true }
                    KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { step(-1); true }
                    else -> super.onKeyDown(k, e)
                }
            }
            3 -> if (k == KeyEvent.KEYCODE_BACK) { closeSettings(); return true }
            1 -> if (k == KeyEvent.KEYCODE_BACK) {
                val b = backItems
                when {
                    previewItem != null -> stopPreview()
                    b != null -> { backItems = null; showItems(b, backTitle) }
                    else -> finish()
                }
                return true
            }
        }
        return super.onKeyDown(k, e)
    }

    // ---------- tocco (telefono e tablet) ----------

    private var tx = 0f
    private var ty = 0f

    /** Sul video: tocco = mostra/nasconde i controlli; scorri su/giù = cambia canale (diretta); scorri di lato = ±10 s. */
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (mode != 2) return super.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { tx = e.x; ty = e.y; return true }
            MotionEvent.ACTION_UP -> {
                val dx = e.x - tx
                val dy = e.y - ty
                val min = 60 * resources.displayMetrics.density
                val live = playing.getOrNull(idx)?.kind == LIVE
                when {
                    Math.abs(dx) < min && Math.abs(dy) < min ->
                        if (overlay.visibility == View.VISIBLE) hideOverlay() else showOverlay(false)
                    Math.abs(dy) > Math.abs(dx) -> if (live) step(if (dy < 0) 1 else -1) else showOverlay(false)
                    !live || seekable() -> { seek(if (dx > 0) 10000 else -10000); showOverlay(false) }
                }
                return true
            }
        }
        return true
    }

    override fun onStop() { super.onStop(); saveProgress(); player.pause() }
    override fun onStart() {
        super.onStart()
        scadiCache()
        ui.removeCallbacks(aggiornaLista); ui.postDelayed(aggiornaLista, 30 * 60_000L)
        if (mode == 2 || previewItem != null) player.play()
    }
    override fun onDestroy() { super.onDestroy(); ui.removeCallbacksAndMessages(null); player.release() }
}

