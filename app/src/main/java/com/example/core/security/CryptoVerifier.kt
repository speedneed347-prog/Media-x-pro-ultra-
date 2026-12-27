package com.example.core.security

import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Locale
import java.util.zip.ZipInputStream

data class VerificationResult(
    val sha256Ok: Boolean,
    val signatureOk: Boolean,
    val abiOk: Boolean,
    val payloadSafe: Boolean,
    val computedSha256: String,
    val reason: String,
    val sizeOk: Boolean = true,
    val identityOk: Boolean = true,
    val versionOk: Boolean = true,
    val fileHashesOk: Boolean = true,
    val expectedSha256: String = "",
    val expectedSizeBytes: Long? = null,
    val actualSizeBytes: Long = 0L,
    val failedChecks: List<String> = emptyList(),
) {
    val allPassed: Boolean
        get() = sha256Ok && signatureOk && sizeOk && abiOk && identityOk && versionOk && fileHashesOk && payloadSafe
}

class CryptoVerifier {

    private val pinnedPublicKey: PublicKey by lazy {
        val der = Base64.decode(TrustedKeyPin.PUBLIC_KEY_SPKI_BASE64, Base64.DEFAULT)
        val keySpec = X509EncodedKeySpec(der)
        KeyFactory.getInstance("EC").generatePublic(keySpec)
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(8192)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyEcdsaSignature(data: ByteArray, signatureBase64: String): Boolean {
        if (signatureBase64.isBlank()) return false
        return try {
            val sigBytes = Base64.decode(signatureBase64.trim(), Base64.DEFAULT)
            val sig = Signature.getInstance(TrustedKeyPin.ALGORITHM)
            sig.initVerify(pinnedPublicKey)
            sig.update(data)
            sig.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    fun isAbiCompatible(packageAbi: String): Boolean {
        if (packageAbi.equals("universal", ignoreCase = true) ||
            packageAbi.equals("noarch", ignoreCase = true)
        ) {
            return true
        }
        return Build.SUPPORTED_ABIS.any { it.equals(packageAbi, ignoreCase = true) }
    }

    fun isPayloadZipSafe(zipBytes: ByteArray): Pair<Boolean, String> {
        return try {
            var entryCount = 0
            ZipInputStream(zipBytes.inputStream()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val name = entry.name
                    if (name.contains("..") || name.startsWith("/") || name.startsWith("\\")) {
                        return false to "Rejected unsafe path traversal entry: $name"
                    }
                    val lower = name.lowercase(Locale.ROOT)
                    val blocked = TrustedKeyPin.BLOCKED_EXECUTABLE_EXTENSIONS.firstOrNull { lower.endsWith(it) }
                    if (blocked != null) {
                        return false to "Blocked dynamic executable ($blocked) under Play Policy: $name"
                    }
                    entryCount++
                    zis.closeEntry()
                }
            }
            if (entryCount == 0) {
                false to "Package archive is empty"
            } else {
                true to "Inspected $entryCount declarative package entries safely"
            }
        } catch (e: Exception) {
            false to "Corrupted ZIP structure: ${e.message ?: "unknown error"}"
        }
    }

    /**
     * Strictly verifies a package archive against manifest expectations:
     * SHA-256, ECDSA P-256 signature, exact artifact byte size, ABI compatibility,
     * package identity/version metadata (when present), per-file SHA-256 hashes,
     * and Play Policy DCL safety.
     *
     * Never derives the expected hash from the untrusted package bytes.
     */
    fun verifyPackage(
        zipBytes: ByteArray,
        expectedSha256: String,
        signatureBase64: String,
        packageAbi: String,
        expectedSizeBytes: Long? = null,
        expectedPackageId: String? = null,
        expectedVersion: String? = null,
        expectedFileHashes: Map<String, String>? = null,
    ): VerificationResult {
        val computed = sha256Hex(zipBytes)
        val actualSize = zipBytes.size.toLong()
        val shaOk = expectedSha256.isNotBlank() && computed.equals(expectedSha256.trim(), ignoreCase = true)
        val sigOk = verifyEcdsaSignature(zipBytes, signatureBase64)
        val sizeOk = expectedSizeBytes == null || actualSize == expectedSizeBytes
        val abiOk = isAbiCompatible(packageAbi)
        val (safe, safeReason) = isPayloadZipSafe(zipBytes)

        var identityOk = true
        var versionOk = true
        var fileHashesOk = true
        var contentDetail: String? = null

        if (safe && (expectedPackageId != null || expectedVersion != null || !expectedFileHashes.isNullOrEmpty())) {
            val contentCheck = inspectArchiveContents(
                zipBytes = zipBytes,
                expectedPackageId = expectedPackageId,
                expectedVersion = expectedVersion,
                expectedFileHashes = expectedFileHashes,
            )
            identityOk = contentCheck.identityOk
            versionOk = contentCheck.versionOk
            fileHashesOk = contentCheck.fileHashesOk
            contentDetail = contentCheck.detail
        }

        val failedChecks = buildList {
            if (!shaOk) add("SHA-256")
            if (!sigOk) add("ECDSA-P256")
            if (!sizeOk) add("SIZE")
            if (!abiOk) add("ABI")
            if (!identityOk) add("PACKAGE_ID")
            if (!versionOk) add("VERSION")
            if (!fileHashesOk) add("FILE_HASHES")
            if (!safe) add("PAYLOAD_SAFETY")
        }

        val reason = when {
            !shaOk -> "SHA-256 mismatch (expected ${expectedSha256.take(12)}…, actual ${computed.take(12)}…)"
            !sigOk -> "ECDSA P-256 signature verification failed against pinned key ${TrustedKeyPin.KEY_ID}"
            !sizeOk -> "Artifact size mismatch (expected $expectedSizeBytes bytes, actual $actualSize bytes)"
            !abiOk -> "Package ABI '$packageAbi' incompatible with device ABIs (${Build.SUPPORTED_ABIS.joinToString()})"
            !identityOk -> contentDetail ?: "Package identity mismatch"
            !versionOk -> contentDetail ?: "Package version mismatch"
            !fileHashesOk -> contentDetail ?: "Inner archive file SHA-256 mismatch"
            !safe -> safeReason
            else -> "Verified SHA-256 (${computed.take(12)}…), ECDSA P-256, size, ABI ($packageAbi), and payload safety"
        }

        return VerificationResult(
            sha256Ok = shaOk,
            signatureOk = sigOk,
            abiOk = abiOk,
            payloadSafe = safe,
            computedSha256 = computed,
            reason = reason,
            sizeOk = sizeOk,
            identityOk = identityOk,
            versionOk = versionOk,
            fileHashesOk = fileHashesOk,
            expectedSha256 = expectedSha256,
            expectedSizeBytes = expectedSizeBytes,
            actualSizeBytes = actualSize,
            failedChecks = failedChecks,
        )
    }

    private data class ArchiveContentCheck(
        val identityOk: Boolean,
        val versionOk: Boolean,
        val fileHashesOk: Boolean,
        val detail: String?,
    )

    private fun inspectArchiveContents(
        zipBytes: ByteArray,
        expectedPackageId: String?,
        expectedVersion: String?,
        expectedFileHashes: Map<String, String>?,
    ): ArchiveContentCheck {
        return try {
            val foundFiles = mutableMapOf<String, ByteArray>()
            ZipInputStream(zipBytes.inputStream()).use { zis ->
                while (true) {
                    val entry = zis.nextEntry ?: break
                    if (!entry.isDirectory) {
                        foundFiles[entry.name] = zis.readBytes()
                    }
                    zis.closeEntry()
                }
            }

            // Verify package identity & version when declared in engine.json
            val engineJsonBytes = foundFiles["engine.json"]
            if (engineJsonBytes != null) {
                val obj = JSONObject(String(engineJsonBytes, Charsets.UTF_8))
                val actualId = obj.optString("id", "").trim()
                if (!expectedPackageId.isNullOrBlank() && actualId.isNotEmpty() && actualId != expectedPackageId) {
                    return ArchiveContentCheck(
                        identityOk = false,
                        versionOk = true,
                        fileHashesOk = true,
                        detail = "Package identity mismatch (expected '$expectedPackageId', actual '$actualId')",
                    )
                }
                val actualVer = obj.optString("version", "").trim()
                if (!expectedVersion.isNullOrBlank() && actualVer.isNotEmpty() && actualVer != expectedVersion) {
                    return ArchiveContentCheck(
                        identityOk = true,
                        versionOk = false,
                        fileHashesOk = true,
                        detail = "Package version mismatch (expected '$expectedVersion', actual '$actualVer')",
                    )
                }
            }

            // Verify per-file SHA-256 hashes declared in the signed manifest
            if (!expectedFileHashes.isNullOrEmpty()) {
                val missing = expectedFileHashes.keys.filter { it !in foundFiles.keys }
                if (missing.isNotEmpty()) {
                    return ArchiveContentCheck(
                        identityOk = true,
                        versionOk = true,
                        fileHashesOk = false,
                        detail = "Archive missing manifest file(s): ${missing.joinToString()}",
                    )
                }
                val unexpected = foundFiles.keys.filter { it !in expectedFileHashes.keys }
                if (unexpected.isNotEmpty()) {
                    return ArchiveContentCheck(
                        identityOk = true,
                        versionOk = true,
                        fileHashesOk = false,
                        detail = "Archive contains unverified extra file(s): ${unexpected.joinToString()}",
                    )
                }
                for ((name, expectedHash) in expectedFileHashes) {
                    val actualHash = sha256Hex(foundFiles.getValue(name))
                    if (!actualHash.equals(expectedHash, ignoreCase = true)) {
                        return ArchiveContentCheck(
                            identityOk = true,
                            versionOk = true,
                            fileHashesOk = false,
                            detail = "Inner file '$name' SHA-256 mismatch (expected ${expectedHash.take(12)}…, actual ${actualHash.take(12)}…)",
                        )
                    }
                }
            }

            ArchiveContentCheck(identityOk = true, versionOk = true, fileHashesOk = true, detail = null)
        } catch (e: Exception) {
            ArchiveContentCheck(
                identityOk = true,
                versionOk = true,
                fileHashesOk = false,
                detail = "Archive inspection failed: ${e.message ?: "malformed contents"}",
            )
        }
    }

    fun compareVersions(a: String, b: String): Int {
        val pa = a.split(".", "-", "_").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split(".", "-", "_").map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val maxLen = maxOf(pa.size, pb.size)
        for (i in 0 until maxLen) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    fun satisfiesConstraint(version: String, constraint: String): Boolean {
        val trimmed = constraint.trim()
        return when {
            trimmed.startsWith(">=") -> compareVersions(version, trimmed.removePrefix(">=").trim()) >= 0
            trimmed.startsWith(">") -> compareVersions(version, trimmed.removePrefix(">").trim()) > 0
            trimmed.startsWith("<=") -> compareVersions(version, trimmed.removePrefix("<=").trim()) <= 0
            trimmed.startsWith("<") -> compareVersions(version, trimmed.removePrefix("<").trim()) < 0
            trimmed.startsWith("==") -> compareVersions(version, trimmed.removePrefix("==").trim()) == 0
            else -> compareVersions(version, trimmed) == 0
        }
    }
}
