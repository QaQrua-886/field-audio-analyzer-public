package com.fieldaudio.analyzer.training

import com.fieldaudio.analyzer.desktop.*
import com.fieldaudio.analyzer.project.*
import com.fieldaudio.analyzer.library.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

class ServerTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun trainAnalyzeExportAndCompareWithLocal() {
        val token = UUID.randomUUID().toString()
        val service = TrainingService(tmp.newFolder(), token).start("127.0.0.1", 0)
        fun call(method: String, action: String, bytes: ByteArray? = null, status: Int = 200): ByteArray {
            val c = URL("http://127.0.0.1:" + service.address.port + "/v1/" + action.replace("?", "?project=lab&"))
                .openConnection() as HttpURLConnection
            c.requestMethod = method
            c.readTimeout = 60000
            if (status != 401) c.setRequestProperty("Authorization", "Bearer " + token)
            if (bytes != null) { c.doOutput = true; c.outputStream.use { it.write(bytes) } }
            val code = c.responseCode
            val data = (if (code >= 400) c.errorStream else c.inputStream).use { it.readBytes() }
            c.disconnect()
            assertEquals(if (code == status) "" else String(data), status, code)
            return data
        }
        try {
            call("GET", "project?", status = 401)
            call("PUT", "project?hz=20,250,250,19000", status = 400)
            call("PUT", "project?hz=20,320,4100,19000")
            call("POST", "golden?", byteArrayOf(1,2,3), 400)
            call("POST", "golden?file=ok.wav", wav(tmp.root, "ok.wav", sig = signal(1)).readBytes())
            val stereo = tmp.newFile("train.wav")
            writeTestWav(stereo, 48000, 10.0, signal(20, noiseDb = -50.0), signal(30, humDb = -40.0))
            call("POST", "train?side=L&label=noise&file=pair.wav", stereo.readBytes())
            call("POST", "train?side=R&label=hum&file=pair.wav", stereo.readBytes())
            assertEquals(2, JSONObject(String(call("GET", "project?"))).getInt("samples"))
            val next = tmp.newFile("next.wav")
            writeTestWav(next, 48000, 10.0, signal(29, noiseDb = -50.0), signal(39, humDb = -40.0))
            val results = JSONObject(String(call("POST", "analyze?", next.readBytes()))).getJSONArray("results")
            assertEquals(2, results.length())
            val store = ProjectStore(tmp.newFolder())
            val pack = readArchive(call("GET", "export?").inputStream(), tmp.newFolder())
            val imported = store.import(pack, ImportMode.NEW)
            assertEquals(320, imported.bands.mid)
            val lib = LibraryStore(store)
            val ref = goldenRef(store, imported.id)!!
            val parts = prepareWavs(next) {}
            try {
                parts.forEachIndexed { index, part ->
                    val result = results.getJSONObject(index)
                    val type = listOf("noise", "hum")[index]
                    val candidate = result.getJSONArray("candidates").getJSONObject(0)
                    assertEquals(type, candidate.getString("type"))
                    assertEquals(result.toString(), type, result.getJSONObject("image").getString("type"))
                    assertTrue(result.getJSONArray("checks").length() > 0)
                    val report = openWav(part.file).use { analyze(ref, it, imported.sensitivity) }
                    val local = matchFor(lib, imported.id, report)!!
                    assertEquals(local.guesses.first().similarity, candidate.getInt("similarity"))
                    assertEquals(local.image!!.guess!!.similarity, result.getJSONObject("image").getInt("similarity"))
                }
            } finally { parts.forEach { it.file.delete() } }
        } finally { service.stop(0) }
    }
}
