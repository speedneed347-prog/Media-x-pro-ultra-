package com.example.core.manifest

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.example.core.security.CryptoVerifier
import com.example.core.security.TrustedKeyPin
import com.example.core.storage.EngineFileStore
import com.example.data.model.NetworkTelemetry
import com.example.data.model.SignedManifest
import com.example.data.model.SignedPackageEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.InetAddress
import java.util.concurrent.TimeUnit

class ManifestRepository(
    private val context: Context,
    private val fileStore: EngineFileStore,
    private val verifier: CryptoVerifier,
) {
    private val httpsClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    suspend fun loadVerifiedOfflineManifest(): SignedManifest = withContext(Dispatchers.IO) {
        val manifestBytes = fileStore.readAssetBytes("recovery/manifest.json")
        val signatureB64 = String(fileStore.readAssetBytes("recovery/manifest.sig"), Charsets.UTF_8).trim()
        val sigValid = verifier.verifyEcdsaSignature(manifestBytes, signatureB64)
        val root = JSONObject(String(manifestBytes, Charsets.UTF_8))

        val pkgsArray = root.getJSONArray("packages")
        val packages = buildList(pkgsArray.length()) {
            for (i in 0 until pkgsArray.length()) {
                val obj = pkgsArray.getJSONObject(i)
                val reqObj = obj.optJSONObject("requires") ?: JSONObject()
                val requiresMap = buildMap<String, String> {
                    val keys = reqObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, reqObj.getString(k))
                    }
                }
                val hashObj = obj.optJSONObject("fileHashes") ?: JSONObject()
                val hashesMap = buildMap<String, String> {
                    val keys = hashObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        put(k, hashObj.getString(k))
                    }
                }
                add(
                    SignedPackageEntry(
                        id = obj.getString("id"),
                        name = obj.getString("name"),
                        category = obj.getString("category"),
                        version = obj.getString("version"),
                        channel = obj.getString("channel"),
                        abi = obj.getString("abi"),
                        updateType = obj.getString("updateType"),
                        assetFile = obj.getString("assetFile"),
                        sizeBytes = obj.getLong("sizeBytes"),
                        sha256 = obj.getString("sha256"),
                        signature = obj.getString("signature"),
                        requires = requiresMap,
                        description = obj.getString("description"),
                        fileHashes = hashesMap,
                    ),
                )
            }
        }

        SignedManifest(
            manifestVersion = root.getString("manifestVersion"),
            generatedAtEpochMs = root.getLong("generatedAtEpochMs"),
            minAppVersionCode = root.getInt("minAppVersionCode"),
            keyId = root.getString("keyId"),
            algorithm = root.getString("algorithm"),
            httpsEndpoint = root.getString("httpsEndpoint"),
            signatureValid = sigValid,
            verificationNote = if (sigValid) {
                "Manifest signature verified with pinned EC P-256 key (${TrustedKeyPin.KEY_ID})"
            } else {
                "REJECTED: Manifest signature failed verification against pinned key!"
            },
            rawSignatureB64 = signatureB64,
            packages = packages,
        )
    }

    suspend fun probeNetwork(endpoint: String = TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS): NetworkTelemetry =
        withContext(Dispatchers.IO) {
            val effectiveEndpoint = if (endpoint.isBlank() || endpoint.contains(".invalid", ignoreCase = true)) {
                TrustedKeyPin.MANIFEST_ENDPOINT_HTTPS
            } else {
                endpoint
            }

            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            val caps = if (network != null) cm.getNetworkCapabilities(network) else null

            val isConnected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
            val isValidated = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
            val isMetered = cm.isActiveNetworkMetered
            val transport = when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Cellular"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
                else -> "Other"
            }

            require(effectiveEndpoint.startsWith("https://")) {
                "Insecure non-HTTPS endpoint rejected by security policy"
            }

            val host = try {
                java.net.URI(effectiveEndpoint).host ?: ""
            } catch (_: Exception) {
                ""
            }

            var dnsOk = false
            var tlsOk = false
            var latencyMs: Long? = null
            var probeDetail: String

            if (!isConnected) {
                probeDetail = "Device offline — using cryptographically signed bundled recovery vault."
            } else {
                val start = System.currentTimeMillis()
                try {
                    InetAddress.getByName(host)
                    dnsOk = true
                    val req = Request.Builder().url(effectiveEndpoint).head().build()
                    httpsClient.newCall(req).execute().use { resp ->
                        latencyMs = System.currentTimeMillis() - start
                        tlsOk = resp.isSuccessful
                        probeDetail = if (resp.isSuccessful) {
                            "HTTPS TLS handshake succeeded (HTTP ${resp.code}, ${latencyMs}ms)."
                        } else {
                            "HTTPS server returned HTTP ${resp.code} — offline recovery vault active."
                        }
                    }
                } catch (e: Exception) {
                    latencyMs = System.currentTimeMillis() - start
                    probeDetail = if (!dnsOk) {
                        "DNS lookup unavailable for $host (${e.javaClass.simpleName}) — signed offline recovery vault ready."
                    } else {
                        "TLS connection unavailable (${e.javaClass.simpleName}) — signed offline recovery vault ready."
                    }
                }
            }

            NetworkTelemetry(
                isConnected = isConnected,
                isValidated = isValidated,
                isMetered = isMetered,
                transportType = transport,
                httpsEndpoint = effectiveEndpoint,
                dnsResolved = dnsOk,
                tlsReachable = tlsOk,
                latencyMs = latencyMs,
                probeDetail = probeDetail,
                usingOfflineFallback = !tlsOk,
                checkedAtEpochMs = System.currentTimeMillis(),
            )
        }
}
