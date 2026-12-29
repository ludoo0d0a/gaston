package fr.geoking.gaston.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the Play release script: blank / malformed key must fail without echoing the secret.
 * Manifest probe behaviour is covered with a local HTTP stub when available.
 */
class RequireGastonApiKeyScriptTest {

    private val script = File("scripts/require-gaston-api-key.sh").takeIf { it.isFile }
        ?: File("../scripts/require-gaston-api-key.sh")

    @Test
    fun blankKeyExitsOneWithoutPrintingSecret() {
        assertTrue("script missing at ${script.absolutePath}", script.isFile)
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = ""
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        assertEquals(1, code)
        assertTrue(out.contains("GASTON_API_KEY is missing or empty"))
        assertFalseContainsSecretLikeValue(out)
    }

    @Test
    fun whitespaceOnlyKeyExitsOne() {
        assertTrue(script.isFile)
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = "  \n\t  "
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        assertEquals(1, code)
        assertTrue(out.contains("blank after trimming") || out.contains("missing or empty"))
    }

    @Test
    fun nonAsciiKeyExitsOneWithoutEchoingValue() {
        assertTrue(script.isFile)
        val secret = "super•secret•bullets"
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = secret
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        assertEquals(1, code)
        assertTrue(out.contains("visible ASCII") || out.contains("outside visible"))
        assertTrue(!out.contains(secret))
        assertTrue(!out.contains("•"))
    }

    @Test
    fun keyWithInternalSpaceExitsOne() {
        assertTrue(script.isFile)
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = "bad key"
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        assertEquals(1, code)
        assertTrue(out.contains("whitespace") || out.contains("visible ASCII"))
    }

    @Test
    fun presentKeyExitsZeroOrWarnsWithoutEchoingValue() {
        // Without a live Worker this may warn-and-continue (exit 0) after retries, or
        // succeed if the default Worker accepts a dummy key (unlikely → warn path).
        assertTrue(script.isFile)
        val secret = "super-secret-play-key-do-not-echo"
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = secret
        // Point at an unreachable host so we exercise retry+warn without depending on prod.
        builder.environment()["GASTON_API_BASE_URL"] = "http://127.0.0.1:1"
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        assertEquals(0, code)
        assertTrue(out.contains("present") || out.contains("warning") || out.contains("Could not verify"))
        assertTrue(!out.contains(secret))
    }

    @Test
    fun http401FromLocalStubFailsRelease() {
        assertTrue(script.isFile)
        // Tiny Python HTTP server returning 401 on /v1/tiles/manifest
        val py = """
            import http.server, socketserver, sys
            class H(http.server.BaseHTTPRequestHandler):
                def do_GET(self):
                    self.send_response(401)
                    self.end_headers()
                    self.wfile.write(b'unauthorized')
                def log_message(self, *a): pass
            with socketserver.TCPServer(('127.0.0.1', 0), H) as s:
                print(s.server_address[1], flush=True)
                s.handle_request()
        """.trimIndent()
        val server = ProcessBuilder("python3", "-c", py)
            .redirectErrorStream(true)
            .start()
        val port = server.inputStream.bufferedReader().readLine()?.trim()?.toIntOrNull()
            ?: run {
                server.destroy()
                throw AssertionError("failed to start stub server")
            }
        val secret = "reject-me-key-value"
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = secret
        builder.environment()["GASTON_API_BASE_URL"] = "http://127.0.0.1:$port"
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        server.waitFor()
        assertEquals(1, code)
        assertTrue(out.contains("401") || out.contains("rejected"))
        assertTrue(!out.contains(secret))
    }

    @Test
    fun syncScriptRefusesBlankWithoutEchoing() {
        val sync = File("scripts/sync-gaston-api-key-to-worker.sh").takeIf { it.isFile }
            ?: File("../scripts/sync-gaston-api-key-to-worker.sh")
        assertTrue(sync.isFile)
        val builder = ProcessBuilder("bash", sync.absolutePath)
        builder.environment()["GASTON_API_KEY"] = ""
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        assertEquals(1, p.waitFor())
        assertTrue(out.contains("GASTON_API_KEY missing"))
        assertFalseContainsSecretLikeValue(out)
    }

    private fun assertFalseContainsSecretLikeValue(out: String) {
        // Script must never print a plausible key value; only the variable name.
        assertTrue(!out.contains("APP_API_KEY="))
    }
}
