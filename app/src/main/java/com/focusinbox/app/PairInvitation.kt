package com.focusinbox.app

import org.json.JSONObject
import java.io.IOException
import java.net.URL
import java.util.Base64
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

internal class ExpiredInvitation : Exception()
internal class UpdateSyncServer : IOException()

private fun fingerprint(cert:X509Certificate)=MessageDigest.getInstance("SHA-256")
    .digest(cert.encoded).joinToString("") { "%02x".format(it) }

private const val QR_PREFIX="stillbrief:pair:1:"
private const val LINK_PREFIX="stillbrief://pair#"

internal fun pairingLink(origin:String,code:String,certificate:X509Certificate?):String {
    require(code.matches(Regex("[A-Za-z0-9_-]{43}")))
    val data=JSONObject().put("url",syncOrigin(origin)).put("code",code)
    if(certificate!=null) data.put("sha256",fingerprint(certificate))
    return LINK_PREFIX+Base64.getUrlEncoder().withoutPadding().encodeToString(data.toString().toByteArray())
}

internal class PairInvitation(text:String) {
    val origin:String
    private val code:String
    private val pin:String?

    companion object {
        fun fromLink(text:String):PairInvitation? {
            if(text.length>1400 || !text.startsWith("stillbrief://")) return null
            return try { PairInvitation(text) }
                catch(_:org.json.JSONException) { null } catch(_:IllegalArgumentException) { null }
        }
    }

    init {
        val raw=if(text.startsWith(QR_PREFIX)) text.removePrefix(QR_PREFIX) else {
            val payload=Regex("stillbrief://pair/?#([A-Za-z0-9_-]{1,1366})").matchEntire(text)
            requireNotNull(payload)
            Base64.getUrlDecoder().decode(payload.groupValues[1]).toString(Charsets.UTF_8)
        }
        require(raw.length<=1024)
        val json=JSONObject(raw)
        origin=syncOrigin(json.getString("url"))
        code=json.getString("code").also { require(it.matches(Regex("[A-Za-z0-9_-]{43}"))) }
        pin=if(json.has("sha256")) json.getString("sha256").also {
            require(it.matches(Regex("[0-9a-f]{64}")))
        } else null
        require(json.length()==if(pin==null) 2 else 3)
    }

    private fun verify(cert:X509Certificate) {
        cert.checkValidity()
        if(fingerprint(cert)!=pin) throw CertificateException("Pairing certificate mismatch")
    }

    // A private IP server is identified by the certificate on the trusted desktop.
    // Scope this check to the one exchange. HTTPS still verifies the hostname.
    private fun pinnedFactory()=SSLContext.getInstance("TLS").apply {
        val trust=object:X509TrustManager {
            override fun getAcceptedIssuers()=emptyArray<X509Certificate>()
            override fun checkClientTrusted(chain:Array<X509Certificate>,authType:String) {
                throw CertificateException()
            }
            override fun checkServerTrusted(chain:Array<X509Certificate>,authType:String) {
                verify(chain.firstOrNull() ?: throw CertificateException())
            }
        }
        init(null,arrayOf(trust),null)
    }.socketFactory

    fun claim():String {
        val http=URL("$origin/api/pair/claim").openConnection() as HttpsURLConnection
        try {
            if(pin!=null) http.sslSocketFactory=pinnedFactory()
            http.instanceFollowRedirects=false
            http.connectTimeout=6000
            http.readTimeout=8000
            http.requestMethod="POST"
            http.doOutput=true
            http.setRequestProperty("Content-Type","application/json")
            http.outputStream.use { it.write(JSONObject().put("code",code).toString().toByteArray()) }
            when(http.responseCode) {
                410 -> throw ExpiredInvitation()
                200 -> Unit
                else -> throw IOException("Pairing failed")
            }
            val raw=http.inputStream.limitedText(16384)
            val profile=JSONObject(raw)
            require(profile.getString("url")==origin)
            require(profile.has("certificate")==(pin!=null))
            if(pin!=null) {
                val pem=profile.getString("certificate")
                verify(CertificateFactory.getInstance("X.509").generateCertificate(pem.byteInputStream()) as X509Certificate)
            }
            PlanRemote(raw) // Validate the same profile the sync worker will use before persisting it.
            return raw
        } finally { http.disconnect() }
    }
}
