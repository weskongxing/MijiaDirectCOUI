package com.mijiadirect.coui

import com.mijiadirect.coui.core.net.LanMiotClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanMiotClientTest {

    @Test
    fun rfc1918AndTokenValidation() {
        assertTrue(LanMiotClient.isRfc1918Ipv4("192.168.1.50"))
        assertTrue(LanMiotClient.isRfc1918Ipv4("10.0.0.1"))
        assertTrue(LanMiotClient.isRfc1918Ipv4("172.16.12.5"))
        assertFalse(LanMiotClient.isRfc1918Ipv4("172.32.0.1"))
        assertFalse(LanMiotClient.isRfc1918Ipv4("8.8.8.8"))

        assertTrue(LanMiotClient.isValidHexToken("0123456789abcdef0123456789abcdef"))
        assertFalse(LanMiotClient.isValidHexToken("00000000000000000000000000000000"))
        assertFalse(LanMiotClient.isValidHexToken("ffffffffffffffffffffffffffffffff"))
        assertFalse(LanMiotClient.isValidHexToken("short_token"))

        assertTrue(LanMiotClient.isLanEligibleDid("123456789"))
        assertFalse(LanMiotClient.isLanEligibleDid("blt.3.123"))
        assertFalse(LanMiotClient.isLanEligibleDid("lumi.158d0001"))
    }

    @Test
    fun miioPacketEncryptDecryptRoundtripAndTamperRejection() {
        val token = LanMiotClient.hexToBytes("0123456789abcdef0123456789abcdef")
        val devId = byteArrayOf(0x04, 0x11, 0x22, 0x33)
        val payload = """{"id":42,"method":"set_properties","params":[{"did":"123","siid":2,"piid":1,"value":true}]}"""

        val pkt = LanMiotClient.buildEncryptedPacket(token, devId, 1700000000L, payload)
        assertEquals(0x21.toByte(), pkt[0])
        assertEquals(0x31.toByte(), pkt[1])

        val decrypted = LanMiotClient.decryptPacket(token, pkt)
        assertNotNull(decrypted)
        assertEquals(payload, decrypted)

        // Flip 1 bit in MD5 checksum -> must reject
        val tamperedChecksum = pkt.copyOf()
        tamperedChecksum[20] = (tamperedChecksum[20].toInt() xor 0x01).toByte()
        assertNull(LanMiotClient.decryptPacket(token, tamperedChecksum))

        // Flip 1 bit in ciphertext -> must reject
        val tamperedBody = pkt.copyOf()
        tamperedBody[35] = (tamperedBody[35].toInt() xor 0xFF).toByte()
        assertNull(LanMiotClient.decryptPacket(token, tamperedBody))
    }
}
