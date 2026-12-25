package ua.savchuk.marstek

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class TuyaTest {
    @Test
    fun signsLikeTheReference() {
        val sign = TuyaCloud.sign("secret", "id", "tok", "1000", "GET", "/v1.0/token?grant_type=1", "")
        assertEquals("07D49AF3106272FDA97A91B100C50C3622755626EDB45E78E183A8B1F24C8687", sign)
    }

    private val tokenAnswer = """{"success":true,"result":{"access_token":"a","expire_time":7200}}"""

    @Test
    fun listsSwitchesAndRenewsAnExpiredToken() {
        val urls = mutableListOf<String>()
        var expired = true
        val cloud = TuyaCloud("h", "id", "s") { _, url, headers, _ ->
            urls.add(url.removePrefix("https://h"))
            when {
                "token" in url -> tokenAnswer
                expired -> { expired = false; """{"success":false,"code":1010,"msg":"token is expired"}""" }
                else -> {
                    assertEquals("a", headers["access_token"])
                    """{"success":true,"result":{"has_more":false,"devices":[{"id":"d1","name":"Boiler",
                    "status":[{"code":"switch_1","value":true},{"code":"countdown_1","value":0},
                    {"code":"child_lock","value":false}]}]}}"""
                }
            }
        }
        val device = cloud.devices().single()
        assertEquals(listOf(Channel("switch_1", true)), device.channels)
        assertEquals(2, urls.count { "token" in it })
    }

    @Test
    fun sendsCommandAndReportsFailure() {
        var sent = ""
        val cloud = TuyaCloud("h", "id", "s") { _, url, _, body ->
            if ("token" in url) tokenAnswer else {
                sent = body
                """{"success":false,"code":2001,"msg":"device is offline"}"""
            }
        }
        val error = assertThrows(TuyaException::class.java) { cloud.set("d1", "switch_1", true) }
        assertEquals(2001, error.code)
        assertEquals("""{"commands":[{"code":"switch_1","value":true}]}""", sent)
    }
}
