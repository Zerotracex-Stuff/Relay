package com.zerotracex.relay.mdns

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MdnsProtocolTest {
    @Test
    fun queryRoundTripsQuestions() {
        val bytes = MdnsProtocol.encodeQuery(
            questions = listOf(
                DnsQuestion("Portfolio.LOCAL.", DnsType.A, unicastResponse = true),
                DnsQuestion("_http._tcp.local", DnsType.PTR),
            ),
            authorities = listOf(MdnsProtocol.aRecord("portfolio.local", byteArrayOf(192.toByte(), 168.toByte(), 1, 20))),
        )
        val message = MdnsProtocol.parse(bytes)
        assertNotNull(message)
        assertFalse(message!!.isResponse)
        assertEquals(2, message.questions.size)
        assertEquals("portfolio.local", message.questions[0].name)
        assertEquals(DnsType.A, message.questions[0].type)
        assertTrue(message.questions[0].unicastResponse)
        assertEquals("_http._tcp.local", message.questions[1].name)
        assertFalse(message.questions[1].unicastResponse)
        assertEquals(1, message.authorities.size)
        assertEquals(DnsType.A, message.authorities[0].type)
        assertArrayEquals(byteArrayOf(192.toByte(), 168.toByte(), 1, 20), message.authorities[0].data)
    }

    @Test
    fun responseRoundTripsAllRecordTypes() {
        val ip = byteArrayOf(192.toByte(), 168.toByte(), 1, 42)
        val instance = "portfolio._http._tcp.local"
        val records = listOf(
            MdnsProtocol.aRecord("portfolio.local", ip, ttl = 120, cacheFlush = true),
            MdnsProtocol.ptrRecord("_http._tcp.local", instance),
            MdnsProtocol.srvRecord(instance, "portfolio.local", port = 8080),
            MdnsProtocol.txtRecord(instance, listOf("path=/", "version=1")),
        )
        val bytes = MdnsProtocol.encodeResponse(records)
        val message = MdnsProtocol.parse(bytes)
        assertNotNull(message)
        assertTrue(message!!.isResponse)
        assertTrue(message.authoritative)
        assertEquals(4, message.answers.size)

        val a = message.answers[0]
        assertEquals("portfolio.local", a.name)
        assertEquals(DnsType.A, a.type)
        assertEquals(120L, a.ttl)
        assertTrue(a.cacheFlush)
        assertEquals(MdnsProtocol.CLASS_IN, a.clazz)
        assertArrayEquals(ip, a.data)

        val ptr = message.answers[1]
        assertEquals(DnsType.PTR, ptr.type)
        assertFalse(ptr.cacheFlush)
        assertTrue(ptr.data.isNotEmpty())

        val srv = message.answers[2]
        assertEquals(DnsType.SRV, srv.type)
        assertEquals(8080, ((srv.data[4].toInt() and 0xFF) shl 8) or (srv.data[5].toInt() and 0xFF))

        val txt = message.answers[3]
        assertEquals(DnsType.TXT, txt.type)
        assertEquals("path=/version=1", decodeTxt(txt.data))
    }

    @Test
    fun goodbyeUsesTtlZero() {
        val bytes = MdnsProtocol.encodeResponse(
            listOf(MdnsProtocol.aRecord("portfolio.local", byteArrayOf(10, 0, 0, 1), ttl = 0, cacheFlush = false)),
        )
        val message = MdnsProtocol.parse(bytes)
        assertNotNull(message)
        assertEquals(0L, message!!.answers.single().ttl)
    }

    @Test
    fun legacyUnicastAnswersUsePlainClassAndCappedTtl() {
        val record = MdnsProtocol.aRecord("we.local", byteArrayOf(192.toByte(), 168.toByte(), 1, 7), ttl = 120, cacheFlush = true)
        val legacy = MdnsProtocol.legacyRecord(record)
        assertEquals(MdnsProtocol.CLASS_IN, legacy.clazz)
        assertFalse(legacy.cacheFlush)
        assertEquals(MdnsProtocol.LEGACY_TTL, legacy.ttl)

        // Short TTLs are kept, and the encoded wire class is plain IN (1).
        val shortLived = MdnsProtocol.legacyRecord(record.copy(ttl = 5L))
        assertEquals(5L, shortLived.ttl)
        val bytes = MdnsProtocol.encodeResponse(
            answers = listOf(legacy),
            id = 0x1234,
            questions = listOf(DnsQuestion("we.local", DnsType.A, unicastResponse = false)),
        )
        val parsed = MdnsProtocol.parse(bytes)
        assertNotNull(parsed)
        assertEquals(0x1234, parsed!!.id)
        val answer = parsed.answers.single()
        assertEquals(MdnsProtocol.CLASS_IN, answer.clazz)
        assertFalse(answer.cacheFlush)
        assertEquals(10L, answer.ttl)
        assertFalse(parsed.questions.single().unicastResponse)
    }

    @Test
    fun parserReadsCompressedNames() {
        val out = ByteArrayOutputStream()
        // Header: id 0, response + authoritative, 0 questions, 2 answers.
        out.write(byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 0, 0, 2, 0, 0, 0, 0))
        // Answer 1: printer.local A 192.168.1.5
        val nameOffset = out.size()
        out.write(MdnsProtocol.encodeName("printer.local"))
        out.write(byteArrayOf(0, 1, 0, 1, 0, 0, 0, 120, 0, 4))
        out.write(byteArrayOf(192.toByte(), 168.toByte(), 1, 5))
        // Answer 2: pointer to nameOffset, A 192.168.1.6
        out.write(byteArrayOf(0xC0.toByte(), nameOffset.toByte(), 0, 1, 0, 1, 0, 0, 0, 120, 0, 4))
        out.write(byteArrayOf(192.toByte(), 168.toByte(), 1, 6))

        val message = MdnsProtocol.parse(out.toByteArray())
        assertNotNull(message)
        assertEquals(2, message!!.answers.size)
        assertEquals("printer.local", message.answers[0].name)
        assertEquals("printer.local", message.answers[1].name)
        assertArrayEquals(byteArrayOf(192.toByte(), 168.toByte(), 1, 6), message.answers[1].data)
    }

    @Test
    fun parserRejectsTruncatedAndGarbagePackets() {
        assertNull(MdnsProtocol.parse(byteArrayOf(1, 2, 3)))
        assertNull(MdnsProtocol.parse(ByteArray(12)))
        val valid = MdnsProtocol.encodeResponse(listOf(MdnsProtocol.aRecord("a.local", byteArrayOf(1, 2, 3, 4))))
        assertNull(MdnsProtocol.parse(valid.copyOf(valid.size - 2)))
        assertNull(MdnsProtocol.parse(ByteArray(200) { 0xFF.toByte() }))

        // Claimed answer counts far beyond the packet must not allocate or throw.
        val bogus = ByteArray(12).apply {
            this[6] = 0xFF.toByte()
            this[7] = 0xFF.toByte()
        }
        assertNull(MdnsProtocol.parse(bogus))
    }

    private fun decodeTxt(data: ByteArray): String {
        val builder = StringBuilder()
        var index = 0
        while (index < data.size) {
            val length = data[index].toInt() and 0xFF
            index += 1
            builder.append(String(data, index, length, Charsets.UTF_8))
            index += length
        }
        return builder.toString()
    }
}
