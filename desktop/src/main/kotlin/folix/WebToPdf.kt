package folix

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.WebSocket
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CompletionStage
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Turns a web page or HTML into a PDF with the browser engine that Windows has. The only part of Folix that ever goes
 * online, and only to an address the person has typed. HTML from the person's own hands stays offline.
 */
object WebToPdf {
    /** Paper in inches. */
    data class Paper(val width: Double = 8.27, val height: Double = 11.69, val wide: Boolean = false, val backgrounds: Boolean = true, val margin: Double = 0.4)

    /** A full address from what was typed, or null if it is none. */
    fun address(typed: String): String? {
        val text = typed.trim()
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val full = if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(text)) text else "https://$text"
        val address = try { URI(full) } catch (e: java.net.URISyntaxException) { try { URI(full.replace(Regex("[^\\x21-\\x7E]")) { java.net.URLEncoder.encode(it.value, Charsets.UTF_8) }.replace("|", "%7C")) } catch (e: java.net.URISyntaxException) { return null } }
        return address.toASCIIString().takeIf { address.scheme?.lowercase() in setOf("http", "https") && address.host?.let { host -> '.' in host || host == "localhost" } == true }
    }

    fun ofPage(address: String, target: File, paper: Paper, going: folix.tools.Going = folix.tools.Going()): String = make(address, true, target, paper, going)

    fun ofHtml(html: File, target: File, paper: Paper, going: folix.tools.Going = folix.tools.Going()): String = make(html.toURI().toASCIIString().replaceFirst("file:/", "file:///").replace("file://///", "file:///"), false, target, paper, going)

    /** Returns the title of the page. */
    private fun make(address: String, online: Boolean, target: File, paper: Paper, going: folix.tools.Going): String {
        val program = WordToPdf.browser ?: throw IOException("Microsoft Edge is needed for this and was not found")
        return AppFiles.inTempFolder("web") { folder ->
            val profile = File(folder, "profile").apply { mkdirs() }
            val command = listOfNotNull(
                program.path, "--headless=new", "--disable-gpu", "--no-first-run", "--no-default-browser-check", "--disable-extensions", "--disable-sync", "--disable-background-networking", "--disable-component-update", "--disable-default-apps",
                "--mute-audio", "--remote-debugging-port=0", "--remote-debugging-address=127.0.0.1", "--user-data-dir=${profile.path}", "--window-size=1280,1600",
                if (online) System.getenv("HTTPS_PROXY")?.takeIf { !AppFiles.isWindows }?.let { "--proxy-server=$it" } else "--host-resolver-rules=MAP * ~NOTFOUND , EXCLUDE 127.0.0.1", if (online) null else "--proxy-server=127.0.0.1:9",
                if (System.getProperty("user.name") == "root") "--no-sandbox" else null, "about:blank"
            )
            val process = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(File(folder, "log.txt")).start()
            try {
                val port = File(profile, "DevToolsActivePort")
                val started = System.nanoTime()
                while (!port.exists() || port.readLines().size < 2) { going.at(0.05f); if (!process.isAlive || System.nanoTime() - started > 30e9) throw IOException("Microsoft Edge did not start"); Thread.sleep(50) }
                val (number, path) = port.readLines()
                Talk(URI("ws://127.0.0.1:$number$path")).use { talk ->
                    val page = talk.ask("Target.createTarget", """{"url":"about:blank"}""").text("targetId")
                    val session = talk.ask("Target.attachToTarget", """{"targetId":"$page","flatten":true}""").text("sessionId")
                    talk.ask("Page.enable", "{}", session)
                    val went = talk.ask("Page.navigate", """{"url":${Json.encodeToString(kotlinx.serialization.serializer<String>(), address)}}""", session, 60)
                    went["errorText"]?.let { throw IOException("The page could not be loaded. Check the address and the connection.") }
                    // Until it says that it is ready, and a little longer for pictures that come late.
                    val begun = System.nanoTime()
                    while (talk.value("document.readyState", session) != "complete" && System.nanoTime() - begun < 45e9) { going.at(0.2f + ((System.nanoTime() - begun) / 45e9f) * 0.5f); Thread.sleep(150) }
                    talk.value("(async()=>{const h=document.documentElement;for(let y=0;y<Math.min(h.scrollHeight,30000);y+=800){scrollTo(0,y);await new Promise(r=>setTimeout(r,40))}scrollTo(0,0);if(document.fonts)await document.fonts.ready;return 'ok'})()", session, true)
                    if (online) for (i in 1..8) { going.at(0.7f + i * 0.02f); Thread.sleep(100) }
                    val title = talk.value("document.title", session).ifBlank { talk.value("location.hostname", session) }
                    val made = talk.ask("Page.printToPDF", """{"paperWidth":${paper.width},"paperHeight":${paper.height},"landscape":${paper.wide},"printBackground":${paper.backgrounds},"marginTop":${paper.margin},"marginBottom":${paper.margin},"marginLeft":${paper.margin},"marginRight":${paper.margin},"preferCSSPageSize":false}""", session, 120).text("data")
                    going.at(0.95f)
                    SafeSave.save(target) { it.writeBytes(Base64.getDecoder().decode(made)) }
                    runCatching { talk.ask("Browser.close", "{}", null, 3) }
                    title
                }
            } finally {
                process.waitFor(2, TimeUnit.SECONDS)
                process.descendants().forEach { it.destroyForcibly() }
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            }
        }
    }

    private fun JsonObject.text(name: String) = getValue(name).jsonPrimitive.content

    /** Questions and answers with the browser, on this computer only. */
    private class Talk(address: URI) : java.io.Closeable {
        private val waiting = ConcurrentHashMap<Int, CompletableFuture<JsonObject>>()
        private var last = 0
        private val line: WebSocket = HttpClient.newBuilder().proxy(java.net.ProxySelector.of(null)).build().newWebSocketBuilder().buildAsync(address, object : WebSocket.Listener {
            private val part = StringBuilder()
            override fun onText(webSocket: WebSocket, data: CharSequence, isLast: Boolean): CompletionStage<*>? {
                part.append(data)
                if (isLast) {
                    val answer = Json.parseToJsonElement(part.toString()).jsonObject
                    part.setLength(0)
                    answer["id"]?.let { waiting.remove(it.jsonPrimitive.content.toInt())?.complete(answer) }
                }
                webSocket.request(1)
                return null
            }
            override fun onError(webSocket: WebSocket, error: Throwable) { waiting.values.forEach { it.completeExceptionally(error) } }
            override fun onClose(webSocket: WebSocket, code: Int, reason: String): CompletionStage<*>? { waiting.values.forEach { it.completeExceptionally(IOException("Microsoft Edge has stopped")) }; return null }
        }).get(15, TimeUnit.SECONDS)

        fun ask(method: String, about: String, session: String? = null, seconds: Long = 20): JsonObject {
            val number = ++last
            val answer = CompletableFuture<JsonObject>().also { waiting[number] = it }
            line.sendText("""{"id":$number,"method":"$method","params":$about${if (session != null) ",\"sessionId\":\"$session\"" else ""}}""", true).get(10, TimeUnit.SECONDS)
            val all = try { answer.get(seconds, TimeUnit.SECONDS) } catch (e: java.util.concurrent.TimeoutException) { throw IOException("The page took too long") } catch (e: java.util.concurrent.ExecutionException) { throw IOException("Microsoft Edge has stopped") }
            all["error"]?.let { throw IOException("The page could not be turned into a PDF: ${it.jsonObject["message"]?.jsonPrimitive?.content}") }
            return all.getValue("result").jsonObject
        }

        fun value(script: String, session: String, later: Boolean = false): String {
            val answer = ask("Runtime.evaluate", """{"expression":${Json.encodeToString(kotlinx.serialization.serializer<String>(), script)},"returnByValue":true,"awaitPromise":$later}""", session, 60)
            return answer["result"]?.jsonObject?.get("value")?.jsonPrimitive?.content.orEmpty()
        }

        override fun close() { line.abort() }
    }
}
