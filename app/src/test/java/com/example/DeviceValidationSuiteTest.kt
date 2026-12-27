package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.diagnostics.DeviceValidationRunner
import com.example.core.diagnostics.DiagnosticLogSanitizer
import com.example.core.diagnostics.ValidationStatus
import com.example.core.engine.EngineBootstrapManager
import com.example.core.runtime.EmbeddedPythonBridge
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class DeviceValidationSuiteTest {

    @Test
    fun `diagnostic log sanitizer redacts cookies, tokens, headers, credentials, and query URLs`() {
        val raw = """
            Authorization: Bearer secret_jwt_token_12345
            Cookie: SID=abc123; SAPISID=xyz789
            .youtube.com	TRUE	/	TRUE	1999999999	LOGIN_INFO	very_secret_cookie_val
            URL: https://user:pass@private.example.com/video/watch?token=my_secret&sig=deadbeef#frag
            po_token=po_secret_value_abc
            api_key=AIzaFakeKey123
            Loaded /data/data/com.aistudio.mediax.kpxvqr/files/cookies.txt
        """.trimIndent()

        val cleaned = DiagnosticLogSanitizer.sanitize(raw)
        assertFalse(cleaned.contains("secret_jwt_token_12345"))
        assertFalse(cleaned.contains("SAPISID=xyz789"))
        assertFalse(cleaned.contains("very_secret_cookie_val"))
        assertFalse(cleaned.contains("user:pass"))
        assertFalse(cleaned.contains("my_secret"))
        assertFalse(cleaned.contains("deadbeef"))
        assertFalse(cleaned.contains("po_secret_value_abc"))
        assertFalse(cleaned.contains("AIzaFakeKey123"))
        assertFalse(cleaned.contains("cookies.txt"))
        assertTrue(cleaned.contains("[REDACTED]"))
        assertTrue(cleaned.contains("[REDACTED_COOKIE_LINE]"))
        assertTrue(cleaned.contains("[REDACTED_PATH_AND_QUERY]"))
    }

    @Test
    fun `controlled sandbox self-repair passes all 4 checks without touching real engines`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val verifier = CryptoVerifier()
        val fileStore = EngineFileStore(context, verifier)
        val marker = File(fileStore.mediaxRootDir, "engines/real_marker/version.txt").apply {
            parentFile?.mkdirs()
            writeText("9.9.9")
        }
        try {
            val bridge = EmbeddedPythonBridge.getInstance(context)
            val bootstrap = EngineBootstrapManager(context, fileStore, verifier, pythonBridge = bridge)
            val runner = DeviceValidationRunner(context, fileStore, verifier, bridge, bootstrap)

            val steps = runner.runControlledSelfRepairTest()
            assertEquals(4, steps.size)
            assertTrue("Expected all 4 sandbox repair steps to PASS: $steps", steps.all { it.status == ValidationStatus.PASS })
            // Real engine marker remains completely untouched
            assertEquals("9.9.9", marker.readText())
            // Sandbox directory cleaned up
            assertFalse(File(context.filesDir, "mediax/validation_sandbox").exists())
        } finally {
            marker.parentFile?.deleteRecursively()
        }
    }

    @Test
    fun `diagnostic report clearly renders PASS, FAIL, PENDING, and NOT TESTED labels`() {
        val text = DiagnosticLogSanitizer.buildReportText(
            deviceInfo = "TestDevice • Android 15 (API 35)",
            lastHealthyMs = 0L,
            checks = listOf(),
            updateRows = listOf(),
            fgsStatusLine = "STOPPED (dataSync)",
            recentEngineLogs = listOf("ok log line"),
        )
        assertTrue(text.contains("[NOT TESTED]"))
        assertTrue(text.contains("Last Successful Health Check: Never"))
        assertTrue(text.contains("STOPPED (dataSync)"))
    }
}
