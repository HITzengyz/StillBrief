package com.focusinbox.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PairInvitationTest {
    private val code="x".repeat(43)
    private fun invite(url:String, pin:String?=null)=PairInvitation("stillbrief:pair:1:"+
        JSONObject().put("url",url).put("code",code).put("sha256",pin).toString())

    @Test fun linksHaveTheSameValidationAsScans() {
        val origin="https://plans.example.com"
        val link=pairingLink(origin,code,null)
        assertEquals(origin,PairInvitation.fromLink(link)?.origin)
        assertEquals(origin,PairInvitation.fromLink(link.replace("pair#","pair/#"))?.origin)
        assertNull(PairInvitation.fromLink(link.replace("pair#","pair?")))
        assertNull(PairInvitation.fromLink(link.replace("://pair","://other")))
        assertNull(PairInvitation.fromLink("stillbrief://pair#".plus("x".repeat(1500))))
        fun encode(data:JSONObject)="stillbrief://pair#"+java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(data.toString().toByteArray())
        val data=JSONObject().put("url",origin).put("code",code).put("sha256","f".repeat(64))
        assertEquals(origin,PairInvitation.fromLink(encode(data))?.origin)
        assertNull(PairInvitation.fromLink(encode(data.put("token","secret"))))
        data.remove("token")
        assertNull(PairInvitation.fromLink(encode(data.put("url","http://plans.example.com"))))
    }

    @Test fun onlyAcceptPairCodesForOneHttpsOrigin() {
        val ip="https://192.0.2.1:8443"
        assertEquals(ip,invite(ip,"0".repeat(64)).origin)
        assertEquals("https://plans.example.com",invite("https://plans.example.com").origin)
        for(url in listOf("http://example.com","https://token@example.com",ip+"/a",ip+"?token=1",
            ip+"#anchor","https://localhost:88888","file:///tmp/data"))
            assertThrows(IllegalArgumentException::class.java) { invite(url) }
        assertThrows(IllegalArgumentException::class.java) { invite(ip,"bad") }
        assertThrows(IllegalArgumentException::class.java) { PairInvitation(ip) }
        assertThrows(IllegalArgumentException::class.java) {
            PairInvitation("stillbrief:pair:1:"+JSONObject().put("url",ip).put("code","short"))
        }
    }
}
