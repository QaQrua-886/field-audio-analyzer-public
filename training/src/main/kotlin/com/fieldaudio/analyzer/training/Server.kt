package com.fieldaudio.analyzer.training

import com.fieldaudio.analyzer.audio.*
import com.fieldaudio.analyzer.compare.*
import com.fieldaudio.analyzer.desktop.*
import com.fieldaudio.analyzer.library.*
import com.fieldaudio.analyzer.project.*
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.UUID

private const val MAX_UPLOAD = 256L * 1024 * 1024

private fun HttpExchange.reply(status: Int, json: JSONObject) {
    val bytes = json.toString().toByteArray()
    responseHeaders.set("Content-Type", "application/json; charset=utf-8")
    sendResponseHeaders(status, bytes.size.toLong())
    responseBody.use { it.write(bytes) }
}

/** 每个实例对应一个独立数据目录。顺序处理，训练批次不会与同一项目的推理交错。 */
class TrainingService(root: File, token: String) {
    private val store = ProjectStore(File(root, "projects"))
    private val library = LibraryStore(store)
    private val expected = ("Bearer " + token).toByteArray()
    init { require(token.length >= 24 && token.none { it.isWhitespace() }) { "请设置至少 24 字符的 FAA_TOKEN" } }

    fun start(host: String, port: Int): HttpServer {
        val server = HttpServer.create(InetSocketAddress(host, port), 16)
        server.createContext("/") { exchange ->
            exchange.use { e ->
                try {
                    val auth = e.requestHeaders.getFirst("Authorization").orEmpty().toByteArray()
                    if (!MessageDigest.isEqual(auth, expected)) e.reply(401, JSONObject().put("error", "未授权"))
                    else route(e)
                } catch (ex: Exception) {
                    if (e.responseCode < 0) {
                        val badInput = ex is IllegalArgumentException || ex is UnsupportedAudioException
                        e.reply(if (badInput) 400 else 500, JSONObject().put("error",
                            if (badInput) ex.message else "服务处理失败，请检查数据目录和磁盘空间"))
                    }
                }
            }
        }
        server.start()
        return server
    }

    private fun route(e: HttpExchange) {
        val url = e.requestURI
        val params = url.rawQuery.orEmpty().split("&").associate {
            it.substringBefore("=") to URLDecoder.decode(it.substringAfter("=", ""), Charsets.UTF_8)
        }
        val name = params["project"]?.trim().orEmpty()
        require(name.length in 1..PROJECT_NAME_MAX && name.none { it.isISOControl() }) { "请提供项目名 project" }
        val action = e.requestMethod + " " + url.path
        val current = store.list().firstOrNull { it.name == name }
        if (action == "PUT /v1/project") {
            val hz = params["hz"]?.split(",")?.map { it.trim().toIntOrNull() ?: errorInput("分界必须为整数") }
            val bands = if (hz == null) current?.bands ?: DiagnosticBands() else {
                require(hz.size == 4) { "hz 需要四个频率值" }
                DiagnosticBands(hz[0], hz[1], hz[2], hz[3])
            }
            val project = current ?: store.create(name)
            store.setBands(project.id, bands)
            e.reply(200, JSONObject().put("project", name).put("hz", JSONArray(bands.edges)))
            return
        }
        val p = current ?: errorInput("请先创建项目")
        if (action == "GET /v1/export") {
            e.responseHeaders.set("Content-Type", "application/zip")
            e.sendResponseHeaders(200, 0)
            e.responseBody.use { exportProject(store, p.id, it) }
            return
        }
        if (action == "GET /v1/project") {
            e.reply(200, JSONObject().put("project", name).put("hz", JSONArray(p.bands.edges))
                .put("goldens", p.goldens.count { it.ok }).put("samples", library.samples(p.id).size))
            return
        }
        require(action in listOf("POST /v1/golden", "POST /v1/train", "POST /v1/analyze")) { "未知操作" }
        val label = params["label"]?.trim().orEmpty()
        if (action == "POST /v1/train") require(label.length in 1..64 && label.none { it.isISOControl() }) { "请提供训练标签 label" }
        val fileName = params["file"]?.takeIf { it.length in 1..160 && it.none { c -> c.isISOControl() || c == '/' || c == '\\' } }
            ?: "input.wav"
        val upload = File.createTempFile("faa-upload-", ".wav")
        var parts = emptyList<MonoPart>()
        try {
            upload.outputStream().use { out ->
                val buf = ByteArray(65536)
                var length = 0L
                while (true) {
                    val n = e.requestBody.read(buf)
                    if (n < 0) break
                    length += n
                    require(length <= MAX_UPLOAD) { "最大上传 256 MiB" }
                    out.write(buf, 0, n)
                }
            }
            openWav(upload).use { input ->
                require(input.channels in 1..2 && input.rate in 8000..192000 && input.frames <= input.rate * 600L) {
                    "限 10 分钟内、8–192 kHz 的单声道或双声道 WAV"
                }
            }
            parts = prepareWavs(upload) {}
            val side = params["side"]
            require(side == null || parts.size == 2 && side in listOf("L", "R")) { "side 仅适用于双声道，可填 L 或 R" }
            val reference = if (action == "POST /v1/golden") null else
                goldenRef(store, p.id) ?: errorInput("请先登记 OK 金样")
            val samples = if (reference == null) emptyList() else library.matchable(p.id)
            val names = library.types(p.id).associate { it.id to it.name }
            val results = JSONArray()
            var rejected = false
            for ((index, part) in parts.withIndex()) {
                val channel = if (parts.size == 1) "mono" else if (index == 0) "L" else "R"
                if (side != null && side != channel) continue
                openWav(part.file).use { w ->
                    w.name = if (channel == "mono") fileName else fileName.substringBeforeLast('.') + "_" + channel + ".wav"
                    val result = JSONObject().put("channel", channel).put("file", w.name)
                    val id = UUID.randomUUID().toString()
                    val now = System.currentTimeMillis()
                    if (reference == null) {
                        when (val added = registerToProject(store, p.id, w, now, id)) {
                            is RegisterResult.Ok -> result.put("goldenId", id)
                            is RegisterResult.Rejected -> { result.put("rejected", added.reason); rejected = true }
                        }
                    } else {
                        val report = analyze(reference, w, p.sensitivity)
                        val match = matchReport(report, samples)
                        val diagnosis = diagnose(report, match, p.bands)
                        fun guess(g: TypeGuess) = JSONObject().put("type", names[g.typeId]).put("similarity", g.similarity)
                            .put("references", JSONArray(g.refs)).put("fewSamples", g.fewSamples)
                        result.put("verdict", report.conclusion.verdict.name).put("conclusion", report.conclusion.text)
                            .put("aligned", report.alignment.reliable).put("notes", JSONArray(report.notes))
                            .put("candidates", JSONArray(match?.guesses.orEmpty().map { guess(it) }))
                            .put("image", match?.image?.let { img ->
                                img.guess?.let { guess(it).put("file", img.fileName) } ?: JSONObject().put("reason", img.reason)
                            } ?: JSONObject().put("reason", "无可用训练样本"))
                            .put("checks", JSONArray(diagnosis.checks.map {
                                JSONObject().put("band", it.band).put("evidence", it.evidence).put("action", it.action)
                            })).put("caution", JSONArray(diagnosis.caution))
                        if (action == "POST /v1/train") {
                            val type = if (label.equals("OK", true)) OK_TYPE else library.createType(p.id, label).id
                            library.addSample(p.id, NewSample(setOf(type), "", w.name, "金样组（" + reference.members + " 个）",
                                w.rate, report.alignment.takeIf { it.reliable }?.delaySec, report), id, now)
                            result.put("sampleId", id).put("label", label)
                        }
                    }
                    results.put(result)
                }
            }
            e.reply(if (rejected) 422 else 200, JSONObject().put("project", p.name).put("hz", JSONArray(p.bands.edges)).put("results", results))
        } finally {
            parts.filter { it.file != upload }.forEach { it.file.delete() }
            upload.delete()
        }
    }
}

private fun errorInput(msg: String): Nothing = throw IllegalArgumentException(msg)

fun main() {
    val token = System.getenv("FAA_TOKEN") ?: errorInput("请设置 FAA_TOKEN")
    val root = File(System.getenv("FAA_DATA_DIR") ?: File(System.getProperty("user.home"), ".faa-training").path)
    val server = TrainingService(root, token).start(System.getenv("FAA_HOST") ?: "127.0.0.1",
        System.getenv("FAA_PORT")?.toInt() ?: 8787)
    println("训练接口已启动 " + server.address)
}
