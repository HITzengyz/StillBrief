package com.focusinbox.app

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PairInvitationTest {
    private val code="x".repeat(43)
    private fun invite(url:String, pin:String?=null)=PairInvitation("stillbrief:pair:1:"+
        JSONObject().put("url",url).put("code",code).put("sha256",pin).toString())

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
