package fr.geoking.gaston.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Guards the Play release script: blank key must fail without echoing the secret.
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
    fun presentKeyExitsZeroWithoutEchoingValue() {
        assertTrue(script.isFile)
        val secret = "super-secret-play-key-do-not-echo"
        val builder = ProcessBuilder("bash", script.absolutePath)
        builder.environment()["GASTON_API_KEY"] = secret
        builder.redirectErrorStream(true)
        val p = builder.start()
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        assertEquals(0, code)
        assertTrue(out.contains("present"))
        assertTrue(!out.contains(secret))
    }

    private fun assertFalseContainsSecretLikeValue(out: String) {
        // Script must never print a plausible key value; only the variable name.
        assertTrue(!out.contains("APP_API_KEY="))
    }
}
