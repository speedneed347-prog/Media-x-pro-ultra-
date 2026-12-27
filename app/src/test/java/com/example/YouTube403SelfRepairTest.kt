package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.core.recovery.FailureStage
import com.example.core.recovery.HttpRestrictionType
import com.example.core.recovery.RecoveryCorrection
import com.example.core.recovery.YouTube403SelfRepair
import com.example.core.recovery.YouTubeAuthConfigStore
import com.example.core.security.CryptoVerifier
import com.example.core.storage.EngineFileStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class YouTube403SelfRepairTest {

    private lateinit var context: Context
    private lateinit var authStore: YouTubeAuthConfigStore
    private lateinit var repair: YouTube403SelfRepair

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        authStore = YouTubeAuthConfigStore(context)
        authStore.clearCookies()
        authStore.savePoTokenProviderUrl("")
        val fileStore = EngineFileStore(context, CryptoVerifier())
        repair = YouTube403SelfRepair(fileStore, authStore)
    }

    @Test
    fun `sanitizeUrl redacts sensitive signature and token parameters`() {
        val raw = "https://rr1---sn.googlevideo.com/videoplayback?expire=1900000000&itag=22&sig=SECRET_SIG&pot=SECRET_POT&po_token=XYZ&token=ABC&cookie=SID123&s=SCRAMBLED"
        val sanitized = repair.sanitizeUrl(raw)

        assertTrue(sanitized.contains("expire=1900000000"))
        assertTrue(sanitized.contains("itag=22"))
        assertTrue(sanitized.contains("sig=[REDACTED]"))
        assertTrue(sanitized.contains("pot=[REDACTED]"))
        assertTrue(sanitized.contains("po_token=[REDACTED]"))
        assertTrue(sanitized.contains("token=[REDACTED]"))
        assertTrue(sanitized.contains("cookie=[REDACTED]"))
        assertTrue(sanitized.contains("s=[REDACTED]"))
        assertFalse(sanitized.contains("SECRET_SIG"))
        assertFalse(sanitized.contains("SECRET_POT"))
        assertFalse(sanitized.contains("SID123"))
    }

    @Test
    fun `checkUrlExpiration detects expired and near-expiring URLs`() {
        val now = 1_700_000_000L
        val expiredUrl = "https://rr1.googlevideo.com/videoplayback?expire=${now - 10}"
        val nearExpiredUrl = "https://rr1.googlevideo.com/videoplayback?expire=${now + 15}"
        val freshUrl = "https://rr1.googlevideo.com/videoplayback?expire=${now + 3600}"

        val (isExp1, expVal1) = repair.checkUrlExpiration(expiredUrl, now)
        assertTrue(isExp1)
        assertEquals(now - 10, expVal1)

        val (isExp2, _) = repair.checkUrlExpiration(nearExpiredUrl, now)
        assertTrue(isExp2)

        val (isExp3, expVal3) = repair.checkUrlExpiration(freshUrl, now)
        assertFalse(isExp3)
        assertEquals(now + 3600, expVal3)
    }

    @Test
    fun `diagnose separates HTTP 429 rate limiting from HTTP 403 forbidden`() {
        val report429 = repair.diagnose(
            stage = FailureStage.METADATA_EXTRACTION,
            failingUrl = "https://www.youtube.com/watch?v=abc",
            httpStatusCode = 429,
            responseHeaders = mapOf("Retry-After" to "12"),
        )
        assertEquals(HttpRestrictionType.HTTP_429_RATE_LIMITED, report429.restrictionType)
        assertEquals(12L, report429.retryAfterSec)
        assertEquals(FailureStage.METADATA_EXTRACTION, report429.stage)
        assertFalse(report429.verifiedWorking)

        val report403 = repair.diagnose(
            stage = FailureStage.MEDIA_DOWNLOAD,
            failingUrl = "https://rr2.googlevideo.com/videoplayback?expire=9999999999",
            httpStatusCode = 403,
            requestHeaders = mapOf(
                "User-Agent" to YouTube403SelfRepair.DEFAULT_CLIENT_UA,
                "Accept" to "*/*",
                "Origin" to "https://www.youtube.com",
            ),
        )
        assertEquals(HttpRestrictionType.HTTP_403_FORBIDDEN, report403.restrictionType)
        assertEquals(FailureStage.MEDIA_DOWNLOAD, report403.stage)
        assertFalse(report403.verifiedWorking)
    }

    @Test
    fun `detectPoTokenRequirement catches botguard and challenge headers`() {
        assertTrue(
            repair.detectPoTokenRequirement(
                httpStatus = 403,
                responseBody = "Sign in to confirm you're not a bot (gvs po token required)",
                headers = emptyMap(),
            ),
        )
        assertTrue(
            repair.detectPoTokenRequirement(
                httpStatus = 403,
                responseBody = "",
                headers = mapOf("X-YouTube-Challenge" to "po_token"),
            ),
        )
        assertFalse(
            repair.detectPoTokenRequirement(
                httpStatus = 403,
                responseBody = "Access denied by CDN edge rule",
                headers = emptyMap(),
            ),
        )
    }

    @Test
    fun `validateRequestHeaders flags missing or okhttp UA and missing YouTube context`() {
        val issues = repair.validateRequestHeaders(
            headers = mapOf("User-Agent" to "okhttp/4.12.0"),
            targetUrl = "https://www.youtube.com/watch?v=123",
        )
        assertTrue(issues.any { it.contains("User-Agent") })
        assertTrue(issues.any { it.contains("Accept") })
        assertTrue(issues.any { it.contains("Origin/Referer") })

        val cleanIssues = repair.validateRequestHeaders(
            headers = repair.normalizedClientHeaders(emptyMap(), "https://www.youtube.com/watch?v=123"),
            targetUrl = "https://www.youtube.com/watch?v=123",
        )
        assertTrue(cleanIssues.isEmpty())
    }

    @Test
    fun `canRetryMeaningfully blocks unchanged requests and enforces retry cap`() {
        assertFalse(repair.canRetryMeaningfully(RecoveryCorrection.NONE, attemptNumber = 0))
        assertTrue(repair.canRetryMeaningfully(RecoveryCorrection.UPDATED_YTDLP, attemptNumber = 0))
        assertTrue(repair.canRetryMeaningfully(RecoveryCorrection.REFRESHED_METADATA, attemptNumber = 1))
        assertFalse(repair.canRetryMeaningfully(RecoveryCorrection.REFRESHED_METADATA, attemptNumber = 2))
    }

    @Test
    fun `computeBackoffDelayMs uses Retry-After when present and caps delay`() {
        assertEquals(1_500L, repair.computeBackoffDelayMs(0, null))
        assertEquals(3_500L, repair.computeBackoffDelayMs(1, null))
        assertEquals(7_000L, repair.computeBackoffDelayMs(2, null))
        assertEquals(6_000L, repair.computeBackoffDelayMs(0, 6L))
        assertEquals(15_000L, repair.computeBackoffDelayMs(0, 120L))
    }

    @Test
    fun `parseNetscapeCookies allowlists YouTube hosts and filters expired cookies`() {
        val now = 1_700_000_000L
        val raw = """
            # Netscape HTTP Cookie File
            .youtube.com	TRUE	/	TRUE	${now + 3600}	CONSENT	YES+1
            #HttpOnly_.googlevideo.com	TRUE	/	TRUE	${now + 3600}	PREF	f1=500
            .youtube.com	TRUE	/	TRUE	${now - 10}	EXPIRED_ONE	oldval
            .evil.example.com	TRUE	/	TRUE	${now + 3600}	SESSION	stealme
        """.trimIndent()

        val parsed = authStore.parseNetscapeCookies(raw, nowEpochSec = now)
        assertEquals(2, parsed.size)
        assertTrue(parsed.any { it.name == "CONSENT" && it.domain == ".youtube.com" })
        assertTrue(parsed.any { it.name == "PREF" && it.domain == ".googlevideo.com" })
        assertFalse(parsed.any { it.name == "EXPIRED_ONE" })
        assertFalse(parsed.any { it.domain.contains("evil.example.com") })
    }

    @Test
    fun `savePoTokenProviderUrl enforces HTTPS only`() {
        val httpResult = authStore.savePoTokenProviderUrl("http://insecure.example/token")
        assertTrue(httpResult.isFailure)
        assertNull(authStore.readConfig().poTokenProviderUrl)

        val httpsResult = authStore.savePoTokenProviderUrl("https://legit.example/potoken")
        assertTrue(httpsResult.isSuccess)
        assertEquals("https://legit.example/potoken", authStore.readConfig().poTokenProviderUrl)

        val clearResult = authStore.savePoTokenProviderUrl("")
        assertTrue(clearResult.isSuccess)
        assertNull(authStore.readConfig().poTokenProviderUrl)
    }
}
