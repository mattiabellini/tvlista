package it.mattia.tvlista

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.widget.ImageView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

const val LIVE = 0
const val VOD = 1
const val SERIE = 2
const val EP = 3

/** "utente/deposito" GitHub dove si pubblicano le versioni; vuoto = nessun controllo aggiornamenti. */
const val UPDATE_REPO = "mattiabellini/tvlista"

/** Quanto restano valide le copie degli elenchi (15 minuti). */
const val TTL = 15L * 60 * 1000

const val UA = "Mozilla/5.0 (Linux; Android 11; TV) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Safari/537.36"

class Cat(val id: String, val name: String)
class Item(val id: String, val name: String, val icon: String, val kind: Int, val ext: String = "",
           val plot: String = "", val rating: String = "", val backdrop: String = "", val year: String = "")
class Info(val plot: String, val meta: String, val backdrop: String)

class Store(ctx: Context) {
    private val p = ctx.getSharedPreferences("tv2", 0)

    var server: String
        get() = p.getString("server", "") ?: ""
        set(v) { p.edit().putString("server", v).apply() }

    var user: String
        get() = p.getString("user", "") ?: ""
        set(v) { p.edit().putString("user", v).apply() }

    var pass: String
        get() = p.getString("pass", "") ?: ""
        set(v) { p.edit().putString("pass", v).apply() }

    // ----- impostazioni -----
    fun int(key: String, def: Int): Int = p.getInt("s_$key", def)
    fun setInt(key: String, v: Int) = p.edit().putInt("s_$key", v).apply()

    /** Accesso cancellato, preferiti e posizioni di visione restano. */
    fun clear() = p.edit().remove("server").remove("user").remove("pass").apply()

    // ----- posizione di visione (film ed episodi) -----
    fun pos(i: Item): Long = p.getLong("p_${i.kind}_${i.id}", 0L)

    fun setPos(i: Item, v: Long) {
        val k = "p_${i.kind}_${i.id}"
        if (v <= 0) p.edit().remove(k).apply() else p.edit().putLong(k, v).apply()
    }

    // ----- preferiti -----
    private val sep = "\u001f"

    private fun favSet(kind: Int): MutableSet<String> = HashSet(p.getStringSet("fav_$kind", emptySet()) ?: emptySet())

    fun favs(kind: Int): List<Item> = favSet(kind).mapNotNull { s ->
        val a = s.split(sep)
        if (a.size >= 5) Item(a[0], a[1], a[2], a[3].toIntOrNull() ?: kind, a[4]) else null
    }.sortedBy { it.name.lowercase() }

    fun favKeys(): Set<String> = (0..2).flatMap { k -> favSet(k).map { "$k:${it.substringBefore(sep)}" } }.toSet()

    /** true se ora è tra i preferiti. */
    fun toggleFav(i: Item): Boolean {
        val set = favSet(i.kind)
        val old = set.firstOrNull { it.substringBefore(sep) == i.id }
        val on = if (old != null) { set.remove(old); false } else { set.add("${i.id}$sep${i.name}$sep${i.icon}$sep${i.kind}$sep${i.ext}"); true }
        p.edit().putStringSet("fav_${i.kind}", set).apply()
        return on
    }
}

/** Client per i server che usano l'interfaccia Xtream Codes (player_api.php). */
class Xtream(server: String, val user: String, val pass: String) {
    val base: String = normalize(server)

    companion object {
        /** Cartella in cui si tengono le copie degli elenchi (impostata all'avvio). */
        var cacheDir: java.io.File? = null

        /** Accetta "host", "host:porta", "http://host:porta/..." e restituisce "http://host:porta". */
        fun normalize(s: String): String {
            var t = s.trim()
            if (!t.startsWith("http://") && !t.startsWith("https://")) t = "http://$t"
            val u = URL(t)
            val port = if (u.port > 0) ":${u.port}" else ""
            return "${u.protocol}://${u.host}$port"
        }

        /** Se l'utente incolla un link tipo http://host/get.php?username=..&password=.. ricava i tre dati. */
        fun fromLink(s: String): Triple<String, String, String>? {
            val t = s.trim()
            if (!t.contains("username=") || !t.contains("password=")) return null
            return try {
                val q = t.substringAfter("?").split("&").filter { it.contains("=") }
                    .associate { it.substringBefore("=") to java.net.URLDecoder.decode(it.substringAfter("="), "UTF-8") }
                Triple(normalize(t), q["username"] ?: return null, q["password"] ?: return null)
            } catch (_: Exception) { null }
        }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private fun fetch(q: String): String {
        val c = URL(q).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", UA)
        c.setRequestProperty("Accept-Encoding", "gzip")
        c.connectTimeout = 10000
        c.readTimeout = 60000
        return try {
            val raw = c.inputStream
            val s = if ("gzip".equals(c.contentEncoding, true)) java.util.zip.GZIPInputStream(raw) else raw
            s.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun md5(s: String) = java.security.MessageDigest.getInstance("MD5").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    /**
     * Con [ttl] > 0 usa e aggiorna una copia su disco: l'elenco compare subito se è recente,
     * e se la rete non risponde si usa l'ultima copia (anche vecchia).
     */
    fun get(action: String = "", extra: String = "", ttl: Long = 0): String {
        val q = "$base/player_api.php?username=${enc(user)}&password=${enc(pass)}" +
            (if (action.isNotEmpty()) "&action=$action" else "") + extra
        val f = if (ttl > 0) cacheDir?.let { java.io.File(it, md5(q)) } else null
        if (f != null && f.exists() && System.currentTimeMillis() - f.lastModified() < ttl) {
            try { return f.readText() } catch (_: Exception) { }
        }
        var last: Exception? = null
        repeat(3) { n ->
            try {
                val t = fetch(q)
                if (f != null) try { f.writeText(t) } catch (_: Exception) { }
                return t
            } catch (e: Exception) { last = e; if (n < 2) Thread.sleep(500) }
        }
        if (f != null && f.exists()) try { return f.readText() } catch (_: Exception) { }
        throw last ?: java.io.IOException("rete")
    }

    /** null se l'accesso va bene, altrimenti il motivo. */
    fun login(): String? = try {
        val ui = JSONObject(get()).optJSONObject("user_info")
        when {
            ui == null || ui.optString("auth") != "1" -> "Nome utente o password non validi"
            ui.optString("status").isNotEmpty() && ui.optString("status") != "Active" -> "Abbonamento non attivo (${ui.optString("status")})"
            else -> null
        }
    } catch (e: Exception) { "Server non raggiungibile: controlla indirizzo e rete" }

    /** Se false (predefinito) le categorie e i contenuti per adulti vengono nascosti. */
    var adult = false

    private fun hidden(name: String) = !adult && Regex("xxx|adult|18\\+|porn", RegexOption.IGNORE_CASE).containsMatchIn(name)

    fun cats(kind: Int): List<Cat> {
        val a = JSONArray(get(when (kind) { LIVE -> "get_live_categories"; VOD -> "get_vod_categories"; else -> "get_series_categories" }, ttl = TTL))
        val out = ArrayList<Cat>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val n = o.optString("category_name")
            if (!hidden(n)) out.add(Cat(o.optString("category_id"), n))
        }
        return out
    }

    fun items(kind: Int, cat: String?): List<Item> {
        val act = when (kind) { LIVE -> "get_live_streams"; VOD -> "get_vod_streams"; else -> "get_series" }
        val out = ArrayList<Item>()
        val want = setOf("stream_id", "series_id", "name", "stream_icon", "cover", "container_extension", "rating", "plot", "releaseDate", "release_date", "is_adult")
        // Lettura a flusso: gli elenchi interi possono pesare decine di MB e non vanno caricati tutti in memoria.
        android.util.JsonReader(java.io.StringReader(get(act, if (cat != null) "&category_id=$cat" else "", ttl = TTL))).use { r ->
            r.beginArray()
            while (r.hasNext()) {
                val m = HashMap<String, String>()
                var bd = ""
                r.beginObject()
                while (r.hasNext()) {
                    val k = r.nextName()
                    if (k == "backdrop_path" && r.peek() == android.util.JsonToken.BEGIN_ARRAY) {
                        r.beginArray(); var first = true
                        while (r.hasNext()) { if (first && r.peek() == android.util.JsonToken.STRING) bd = r.nextString() else r.skipValue(); first = false }
                        r.endArray()
                    } else if (k in want && r.peek() != android.util.JsonToken.BEGIN_ARRAY && r.peek() != android.util.JsonToken.BEGIN_OBJECT) {
                        if (r.peek() == android.util.JsonToken.NULL) { r.nextNull() } else m[k] = r.nextString()
                    } else r.skipValue()
                }
                r.endObject()
                if (!adult && m["is_adult"] == "1") continue
                fun s(k: String) = m[k] ?: ""
                when (kind) {
                    LIVE -> out.add(Item(s("stream_id"), s("name"), s("stream_icon"), LIVE))
                    VOD -> out.add(Item(s("stream_id"), s("name"), s("stream_icon"), VOD, s("container_extension"), rating = s("rating")))
                    else -> out.add(Item(s("series_id"), s("name"), s("cover"), SERIE,
                        plot = s("plot"), rating = s("rating"), backdrop = bd,
                        year = s("releaseDate").ifBlank { s("release_date") }.take(4)))
                }
            }
            r.endArray()
        }
        return out
    }
    /** Trama, genere e sfondo di un film (una richiesta in più, solo quando serve). */
    fun vodInfo(id: String): Info? = try {
        val i = JSONObject(get("get_vod_info", "&vod_id=$id", ttl = TTL)).optJSONObject("info")
        if (i == null) null else {
            val bd = i.optJSONArray("backdrop_path")?.optString(0) ?: ""
            val year = i.optString("releasedate").ifBlank { i.optString("release_date") }.take(4)
            Info(i.optString("plot"), listOf(year, i.optString("genre"), i.optString("duration")).filter { it.isNotBlank() }.joinToString(" · "), bd.ifBlank { i.optString("movie_image") })
        }
    } catch (_: Exception) { null }

    private val minCache = java.util.concurrent.ConcurrentHashMap<String, Int>()
    /** Durata in minuti di un film (dal server, una richiesta; null se non indicata). */
    fun vodMinutes(id: String): Int? {
        minCache[id]?.let { return if (it < 0) null else it }
        val m: Int? = try {
            val i = JSONObject(get("get_vod_info", "&vod_id=$id", ttl = TTL)).optJSONObject("info")
            val secs = i?.optString("duration_secs")?.toIntOrNull() ?: 0
            if (secs > 0) secs / 60 else {
                val p = (i?.optString("duration") ?: "").split(":").mapNotNull { it.trim().toIntOrNull() }
                if (p.size == 3) p[0] * 60 + p[1] else null
            }
        } catch (_: Exception) { null }
        minCache[id] = m ?: -1
        return m
    }

    fun episodes(seriesId: String): List<Item> {
        val j = JSONObject(get("get_series_info", "&series_id=$seriesId", ttl = TTL))
        val out = ArrayList<Item>()
        val eps = j.opt("episodes")
        val groups = ArrayList<JSONArray>()
        if (eps is JSONObject) {
            val keys = eps.keys().asSequence().toList().sortedBy { it.toIntOrNull() ?: 0 }
            for (k in keys) eps.optJSONArray(k)?.let { groups.add(it) }
        } else if (eps is JSONArray) {
            for (i in 0 until eps.length()) eps.optJSONArray(i)?.let { groups.add(it) }
        }
        for (g in groups) for (i in 0 until g.length()) {
            val e = g.getJSONObject(i)
            val info = e.optJSONObject("info")
            val s = e.optString("season").ifBlank { "1" }
            val n = e.optString("episode_num")
            out.add(Item(e.optString("id"), "S${s}E$n · ${e.optString("title")}", info?.optString("movie_image") ?: "", EP, e.optString("container_extension")))
        }
        return out
    }

    /** Programma in onda e prossimo: due righe di testo, vuote se la guida non c'è. */
    fun epg(streamId: String): List<String> = try {
        val a = JSONObject(get("get_short_epg", "&stream_id=$streamId&limit=2")).optJSONArray("epg_listings") ?: JSONArray()
        val hm = java.text.SimpleDateFormat("HH:mm", java.util.Locale.ITALY)
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val t = String(android.util.Base64.decode(o.optString("title"), android.util.Base64.DEFAULT), Charsets.UTF_8)
            val s = o.optString("start_timestamp").toLongOrNull()
            val e = o.optString("stop_timestamp").toLongOrNull()
            val range = if (s != null && e != null) "  ${hm.format(java.util.Date(s * 1000))}–${hm.format(java.util.Date(e * 1000))}" else ""
            (if (i == 0) "Ora: " else "Poi: ") + t + range
        }
    } catch (_: Exception) { emptyList() }

    fun url(i: Item, ext: String? = null): String = when (i.kind) {
        LIVE -> "$base/live/$user/$pass/${i.id}.${ext ?: "m3u8"}"
        VOD -> "$base/movie/$user/$pass/${i.id}.${i.ext.ifBlank { "mp4" }}"
        else -> "$base/series/$user/$pass/${i.id}.${i.ext.ifBlank { "mp4" }}"
    }
}
