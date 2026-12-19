package it.mattia.tvlista

import java.io.BufferedInputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import kotlin.concurrent.thread

/** Piccola pagina web sulla TV: dal telefono si scrivono server, utente e password senza usare il telecomando. */
class Web(private val store: Store, var onLogin: (String, String, String) -> Unit) {
    val port = 8080

    /** Testo scritto dal telefono nella ricerca. */
    var onSearch: (String) -> Unit = { }

    private var started = false

    fun start() {
        if (started) return
        started = true
        thread(isDaemon = true) {
            try {
                val ss = ServerSocket(port)
                while (true) {
                    val s = ss.accept()
                    thread(isDaemon = true) { try { handle(s) } catch (_: Exception) { } }
                }
            } catch (_: Exception) { }
        }
    }

    private fun handle(s: Socket) {
        s.use {
            s.soTimeout = 8000
            val inp = BufferedInputStream(s.getInputStream())
            fun line(): String {
                val sb = StringBuilder()
                while (true) {
                    val c = inp.read()
                    if (c < 0 || c == '\n'.code) break
                    if (c != '\r'.code) sb.append(c.toChar())
                }
                return sb.toString()
            }
            val req = line()
            var len = 0
            while (true) {
                val h = line()
                if (h.isEmpty()) break
                if (h.lowercase().startsWith("content-length:")) len = h.substring(15).trim().toIntOrNull() ?: 0
            }
            val body = if (len > 0) {
                val b = ByteArray(len)
                var n = 0
                while (n < len) {
                    val r = inp.read(b, n, len - n)
                    if (r < 0) break
                    n += r
                }
                String(b, 0, n, Charsets.UTF_8)
            } else ""
            val form = body.split("&").filter { it.contains("=") }.associate {
                URLDecoder.decode(it.substringBefore("="), "UTF-8") to URLDecoder.decode(it.substringAfter("="), "UTF-8")
            }
            val out = s.getOutputStream()
            if (req.startsWith("POST /search")) {
                onSearch(form["q"] ?: "")
                out.write("HTTP/1.1 204 No Content\r\nConnection: close\r\n\r\n".toByteArray())
            } else if (req.startsWith("POST")) {
                val srv = form["server"]?.trim() ?: ""
                val usr = form["user"]?.trim() ?: ""
                val pwd = form["pass"] ?: ""
                if (srv.isNotEmpty()) onLogin(srv, usr, pwd)
                out.write("HTTP/1.1 303 See Other\r\nLocation: /?ok=1\r\nConnection: close\r\n\r\n".toByteArray())
            } else {
                val html = page(req.contains("ok=1")).toByteArray(Charsets.UTF_8)
                out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${html.size}\r\nConnection: close\r\n\r\n").toByteArray())
                out.write(html)
            }
            out.flush()
        }
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun page(ok: Boolean): String = """<!DOCTYPE html><html lang="it"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>Extra TV</title><style>
body{font-family:system-ui,sans-serif;background:#0f172a;color:#e2e8f0;margin:0;padding:18px;max-width:560px;margin:auto}
.ok{background:#14532d;border-radius:10px;padding:12px;margin:10px 0}
h1{font-size:24px}label{display:block;margin-top:14px;color:#38bdf8;font-size:14px}
input{width:100%;box-sizing:border-box;padding:14px;border-radius:10px;border:0;font-size:16px;margin:6px 0}
button{background:#38bdf8;color:#0f172a;border:0;border-radius:10px;padding:14px 18px;font-size:16px;font-weight:600;margin-top:18px;width:100%}
</style></head><body><h1>📺 Extra TV</h1>${if (ok) "<div class=\"ok\">✅ Inviato alla TV: sta effettuando l'accesso.</div>" else ""}<label>🔎 Cerca sulla TV (scrivi e compare subito)</label>
<input id="q" placeholder="Nome canale, film o serie" autocapitalize="off" autocorrect="off" autocomplete="off" oninput="clearTimeout(window.t);var v=this.value;window.t=setTimeout(function(){fetch('/search',{method:'POST',headers:{'Content-Type':'application/x-www-form-urlencoded'},body:'q='+encodeURIComponent(v)})},300)">
<p>Scrivi qui i dati del tuo servizio: la TV effettua l'accesso da sola. Puoi anche incollare il link completo (get.php o m3u) nel primo campo e lasciare gli altri vuoti.</p>
<form method="post" action="/login">
<label>Indirizzo del server o link completo</label><input name="server" value="${esc(store.server)}" placeholder="http://esempio.com:8080" autocapitalize="off" autocorrect="off">
<label>Nome utente</label><input name="user" value="${esc(store.user)}" autocapitalize="off" autocorrect="off">
<label>Password</label><input name="pass" type="password" value="">
<button>Accedi</button></form></body></html>"""
}

