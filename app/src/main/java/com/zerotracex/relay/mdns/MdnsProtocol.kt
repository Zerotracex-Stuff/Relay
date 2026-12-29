package com.zerotracex.relay.mdns

import java.io.ByteArrayOutputStream
import java.util.Locale

data class DnsQuestion(
    val name: String,
    val type: Int,
    val unicastResponse: Boolean = false,
)

data class DnsRecord(
    val name: String,
    val type: Int,
    val clazz: Int = MdnsProtocol.CLASS_IN,
    val ttl: Long = MdnsProtocol.DEFAULT_TTL,
    val cacheFlush: Boolean = false,
    val data: ByteArray,
)

data class DnsMessage(
    val id: Int,
    val isResponse: Boolean,
    val authoritative: Boolean,
    val questions: List<DnsQuestion>,
    val answers: List<DnsRecord>,
    val authorities: List<DnsRecord>,
    val additionals: List<DnsRecord>,
)

object DnsType {
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val AAAA = 28
    const val SRV = 33
    const val ANY = 255
}

/**
 * Small, dependency-free mDNS/DNS wire codec. Writes uncompressed names and
 * reads compressed ones, which is all the responder needs to announce
 * per-site `.local` A records and answer standard mDNS queries.
 */
object MdnsProtocol {
    const val CLASS_IN = 1
    const val DEFAULT_TTL = 120L
    const val FLAG_QR = 0x8000
    const val FLAG_AA = 0x0400
    const val CLASS_FLUSH = 0x8000
    const val QU_BIT = 0x8000
    const val MAX_PACKET = 9000
    const val LEGACY_TTL = 10L

    /**
     * RFC 6762 section 6.7: legacy unicast responses (queries from a source
     * port other than 5353, such as Android's one-shot `.local` resolver)
     * must not set the cache-flush bit and must cap TTLs at 10 seconds.
     * Some resolvers reject any answer whose class is not plain IN.
     */
    fun legacyRecord(record: DnsRecord): DnsRecord =
        record.copy(ttl = minOf(record.ttl, LEGACY_TTL), cacheFlush = false)

    fun normalizeName(name: String): String =
        name.trim().trimEnd('.').lowercase(Locale.US)

    fun encodeName(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        val trimmed = name.trim().trimEnd('.')
        if (trimmed.isNotEmpty()) {
            trimmed.split('.').forEach { label ->
                val bytes = label.toByteArray(Charsets.UTF_8)
                require(bytes.isNotEmpty() && bytes.size <= 63) { "Invalid DNS label" }
                out.write(bytes.size)
                out.write(bytes)
            }
        }
        out.write(0)
        return out.toByteArray()
    }

    fun aRecord(host: String, ipv4: ByteArray, ttl: Long = DEFAULT_TTL, cacheFlush: Boolean = true): DnsRecord {
        require(ipv4.size == 4) { "IPv4 address must be 4 bytes" }
        return DnsRecord(normalizeName(host), DnsType.A, ttl = ttl, cacheFlush = cacheFlush, data = ipv4.copyOf())
    }

    fun aaaaRecord(host: String, ipv6: ByteArray, ttl: Long = DEFAULT_TTL, cacheFlush: Boolean = true): DnsRecord {
        require(ipv6.size == 16) { "IPv6 address must be 16 bytes" }
        return DnsRecord(normalizeName(host), DnsType.AAAA, ttl = ttl, cacheFlush = cacheFlush, data = ipv6.copyOf())
    }

    fun ptrRecord(name: String, target: String, ttl: Long = DEFAULT_TTL): DnsRecord =
        DnsRecord(normalizeName(name), DnsType.PTR, ttl = ttl, cacheFlush = false, data = encodeName(target))

    fun srvRecord(
        instance: String,
        targetHost: String,
        port: Int,
        ttl: Long = DEFAULT_TTL,
        cacheFlush: Boolean = true,
    ): DnsRecord {
        val out = ByteArrayOutputStream()
        writeU16(out, 0)
        writeU16(out, 0)
        writeU16(out, port and 0xFFFF)
        out.write(encodeName(targetHost))
        return DnsRecord(normalizeName(instance), DnsType.SRV, ttl = ttl, cacheFlush = cacheFlush, data = out.toByteArray())
    }

    fun txtRecord(
        instance: String,
        entries: List<String> = listOf("path=/"),
        ttl: Long = DEFAULT_TTL,
        cacheFlush: Boolean = true,
    ): DnsRecord {
        val out = ByteArrayOutputStream()
        if (entries.isEmpty()) out.write(0)
        entries.forEach { entry ->
            val bytes = entry.toByteArray(Charsets.UTF_8)
            val size = minOf(bytes.size, 255)
            out.write(size)
            out.write(bytes, 0, size)
        }
        return DnsRecord(normalizeName(instance), DnsType.TXT, ttl = ttl, cacheFlush = cacheFlush, data = out.toByteArray())
    }

    fun encodeQuery(
        questions: List<DnsQuestion>,
        id: Int = 0,
        authorities: List<DnsRecord> = emptyList(),
        additionals: List<DnsRecord> = emptyList(),
    ): ByteArray = encode(id, 0, questions, emptyList(), authorities, additionals)

    fun encodeResponse(
        answers: List<DnsRecord>,
        id: Int = 0,
        questions: List<DnsQuestion> = emptyList(),
        additionals: List<DnsRecord> = emptyList(),
    ): ByteArray = encode(id, FLAG_QR or FLAG_AA, questions, answers, emptyList(), additionals)

    private fun encode(
        id: Int,
        flags: Int,
        questions: List<DnsQuestion>,
        answers: List<DnsRecord>,
        authorities: List<DnsRecord>,
        additionals: List<DnsRecord>,
    ): ByteArray {
        val out = ByteArrayOutputStream()
        writeU16(out, id and 0xFFFF)
        writeU16(out, flags and 0xFFFF)
        writeU16(out, questions.size)
        writeU16(out, answers.size)
        writeU16(out, authorities.size)
        writeU16(out, additionals.size)
        questions.forEach { question ->
            out.write(encodeName(question.name))
            writeU16(out, question.type)
            writeU16(out, CLASS_IN or (if (question.unicastResponse) QU_BIT else 0))
        }
        answers.forEach { writeRecord(out, it) }
        authorities.forEach { writeRecord(out, it) }
        additionals.forEach { writeRecord(out, it) }
        return out.toByteArray()
    }

    private fun writeRecord(out: ByteArrayOutputStream, record: DnsRecord) {
        out.write(encodeName(record.name))
        writeU16(out, record.type)
        writeU16(out, (record.clazz and 0x7FFF) or (if (record.cacheFlush) CLASS_FLUSH else 0))
        writeU32(out, record.ttl)
        writeU16(out, record.data.size)
        out.write(record.data)
    }

    private fun writeU16(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, value: Long) {
        out.write(((value ushr 24) and 0xFF).toInt())
        out.write(((value ushr 16) and 0xFF).toInt())
        out.write(((value ushr 8) and 0xFF).toInt())
        out.write((value and 0xFF).toInt())
    }

    fun parse(bytes: ByteArray): DnsMessage? {
        if (bytes.size < 12 || bytes.size > MAX_PACKET) return null
        return try {
            val reader = Reader(bytes)
            val id = reader.u16()
            val flags = reader.u16()
            val questionCount = reader.u16()
            val answerCount = reader.u16()
            val authorityCount = reader.u16()
            val additionalCount = reader.u16()
            if (questionCount > 64 || answerCount > 256 || authorityCount > 256 || additionalCount > 256) return null
            if (questionCount + answerCount + authorityCount + additionalCount == 0) return null
            val questions = ArrayList<DnsQuestion>(questionCount)
            repeat(questionCount) {
                val name = reader.name() ?: return null
                val type = reader.u16()
                val clazz = reader.u16()
                questions.add(DnsQuestion(name, type, (clazz and QU_BIT) != 0))
            }
            val answers = reader.records(answerCount) ?: return null
            val authorities = reader.records(authorityCount) ?: return null
            val additionals = reader.records(additionalCount) ?: return null
            DnsMessage(
                id = id,
                isResponse = (flags and FLAG_QR) != 0,
                authoritative = (flags and FLAG_AA) != 0,
                questions = questions,
                answers = answers,
                authorities = authorities,
                additionals = additionals,
            )
        } catch (_: Exception) {
            null
        }
    }

    private class Reader(private val data: ByteArray) {
        private var pos = 0

        fun u8(): Int {
            if (pos >= data.size) throw IndexOutOfBoundsException("Truncated DNS message")
            return data[pos++].toInt() and 0xFF
        }

        fun u16(): Int = (u8() shl 8) or u8()

        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

        fun name(): String? {
            val labels = ArrayList<String>()
            var cursor = pos
            var jumped = false
            var jumps = 0
            var total = 0
            while (true) {
                if (cursor >= data.size) return null
                val len = data[cursor].toInt() and 0xFF
                when {
                    len == 0 -> {
                        cursor += 1
                        if (!jumped) pos = cursor
                        break
                    }
                    (len and 0xC0) == 0xC0 -> {
                        if (cursor + 1 >= data.size) return null
                        val pointer = ((len and 0x3F) shl 8) or (data[cursor + 1].toInt() and 0xFF)
                        if (!jumped) {
                            pos = cursor + 2
                            jumped = true
                        }
                        if (pointer >= data.size) return null
                        cursor = pointer
                        if (++jumps > 16) return null
                    }
                    (len and 0xC0) != 0 -> return null
                    else -> {
                        cursor += 1
                        if (len > 63 || cursor + len > data.size) return null
                        total += len + 1
                        if (total > 255) return null
                        labels.add(String(data, cursor, len, Charsets.UTF_8))
                        cursor += len
                        if (!jumped) pos = cursor
                    }
                }
            }
            return normalizeName(labels.joinToString("."))
        }

        fun records(count: Int): List<DnsRecord>? {
            val list = ArrayList<DnsRecord>(count)
            repeat(count) {
                val name = name() ?: return null
                val type = u16()
                val rawClass = u16()
                val ttl = u32()
                val dataLength = u16()
                if (pos + dataLength > data.size) return null
                val rdata = data.copyOfRange(pos, pos + dataLength)
                pos += dataLength
                list.add(
                    DnsRecord(
                        name = name,
                        type = type,
                        clazz = rawClass and 0x7FFF,
                        ttl = ttl,
                        cacheFlush = (rawClass and CLASS_FLUSH) != 0,
                        data = rdata,
                    )
                )
            }
            return list
        }
    }
}
