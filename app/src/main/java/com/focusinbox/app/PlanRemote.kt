package com.focusinbox.app

import org.json.JSONObject
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.URL
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory

internal fun InputStream.limitedText(max:Int):String=bufferedReader().use { reader ->
    val buf=CharArray(4096)
    buildString {
        while(true) {
            val n=reader.read(buf)
            if(n<0) break
            if(length+n>max) throw IOException("File too large")
            append(buf,0,n)
        }
    }
}

internal class InvalidPair : IOException()
internal class RemotePlan(val rev:String,val slots:List<Slot>,val names:Map<String,String>) {
    fun json()=JSONObject().put("rev",rev).put("slots",TimeBookJson.plan(slots).apply {
        slots.forEachIndexed { i,s -> getJSONObject(i).put("name",names.getValue(s.project)) }
    })
    companion object {
        fun parse(obj:JSONObject):RemotePlan {
            val rev=obj.getString("rev")
            require(rev.matches(Regex("[0-9a-f]{32}")))
            val array=obj.getJSONArray("slots")
            val slots=TimeBookJson.readPlan(array)
            val names=slots.indices.associate { i ->
                slots[i].project to array.getJSONObject(i).getString("name").also { require(it.isNotBlank() && it.length<=18) }
            }
            return RemotePlan(rev,slots,names)
        }
    }
}

internal fun syncOrigin(url:String):String {
    val uri=URI.create(url)
    require(uri.scheme=="https" && uri.host!=null && uri.rawAuthority==url.removePrefix("https://") &&
        uri.userInfo==null && (uri.port==-1 || uri.port in 1..65535))
    return url
}

internal class PlanRemote(profile:String) {
    private val data=JSONObject(profile)
    val origin=syncOrigin(data.getString("url"))
    private val token=data.getString("token").also { require(it.matches(Regex("[A-Za-z0-9_-]{40,64}"))) }
    // An optional private TLS certificate applies only to this endpoint. Host checks stay enabled.
    private val certificate=data.optString("certificate").takeIf { it.isNotEmpty() }?.let {
        CertificateFactory.getInstance("X.509").generateCertificate(it.byteInputStream()) as X509Certificate
    }
    private val factory=certificate?.let { cert ->
        val keys=KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null,null); setCertificateEntry("sync",cert)
        }
        val tm=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(keys) }
        SSLContext.getInstance("TLS").apply { init(null,tm.trustManagers,null) }.socketFactory
    }
    var snapshotTag:String?=null
        private set
    private fun request(body:JSONObject?=null,tag:String?=null,route:String="plans"):Pair<Int,JSONObject> {
        val http=URL("$origin/api/$route").openConnection() as HttpsURLConnection
        try {
            factory?.let { http.sslSocketFactory=it }
            http.instanceFollowRedirects=false
            http.connectTimeout=6000; http.readTimeout=if((route=="focus" || route=="relay") && tag!=null) 34000 else 10000
            http.setRequestProperty("Authorization","Bearer "+token)
            if(tag!=null) http.setRequestProperty("If-None-Match",tag)
            if(body!=null) {
                http.requestMethod="POST"; http.doOutput=true
                http.setRequestProperty("Content-Type","application/json")
                http.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val status=http.responseCode
            if(status==304 && tag!=null) return status to JSONObject()
            if(body==null) snapshotTag=http.getHeaderField("ETag")
            val stream=when {
                status==200 -> http.inputStream
                status==409 && body!=null -> http.errorStream ?: throw IOException()
                status==401 || status==403 -> throw InvalidPair()
                route=="pair" && (status==400 || status==404) -> throw UpdateSyncServer()
                route=="relay" && status==404 -> throw UpdateSyncServer()
                route=="briefs" && status in setOf(400,404) -> throw UpdateSyncServer()
                route=="focus" && status==400 && body?.has("clock")==true -> throw UpdateSyncServer()
                else -> throw IOException("HTTP "+status)
            }
            return status to JSONObject(stream.limitedText(8*1024*1024))
        } finally { http.disconnect() }
    }
    fun issueLink():String {
        val (status,invite)=request(JSONObject().put("action","issue").put("ttl",600),route="pair")
        if(status!=200 || invite.optInt("ttl")!=600) throw UpdateSyncServer()
        return pairingLink(origin,invite.getString("code"),certificate)
    }
    fun focus(previous:String?=null):JSONObject? {
        val (status,data)=request(tag=previous?.let { "\""+it+"\"" },route="focus")
        return if(status==304) null else data
    }
    fun relay(tag:String?):Pair<String?,JSONObject?> {
        val (status,data)=request(tag=tag,route="relay")
        return if(status==304) tag to null else snapshotTag to data
    }
    fun brief(payload:JSONObject)=request(body=payload,route="briefs")
    fun publishFocus(payload:JSONObject)=request(body=payload,route="focus")

    fun download()=checkNotNull(changes(null))
    fun changes(tag:String?):Map<LocalDate,RemotePlan>? {
        val (status,data)=request(tag=tag)
        if(status==304) return null
        val days=data.getJSONObject("days")
        return days.keys().asSequence().associate { key ->
            require(key.matches(Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")))
            LocalDate.parse(key) to RemotePlan.parse(days.getJSONObject(key))
        }
    }
    fun upload(k:LocalDate,plan:RemotePlan):Pair<Boolean,RemotePlan> {
        val payload=plan.json().put("date",k.toString()).put("base",plan.rev).apply { remove("rev") }
        val (status,obj)=request(payload)
        val saved=RemotePlan.parse(obj)
        require(status==409 || saved.slots==plan.slots)
        return (status==200) to saved
    }
}
