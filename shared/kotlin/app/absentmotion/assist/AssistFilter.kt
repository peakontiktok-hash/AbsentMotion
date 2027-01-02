package app.absentmotion.assist

import java.security.MessageDigest
import java.text.Normalizer

class Filtered(val text: String, val hits: Int, val personal: Int) {
    val clean: Boolean get() = hits == 0 && personal == 0
}

class AssistFilter(bytes: ByteArray) {
    private val known = HashSet<Long>(bytes.size / HASH * 2).apply {
        for (at in 0..bytes.size - HASH step HASH) add(number(bytes, at))
    }

    fun check(text: String, personal: Boolean = false): Filtered {
        val flat = tidy(text)
        val words = Word.findAll(flat).toList()
        val marked = BooleanArray(words.size)
        for (i in words.indices) {
            val parts = StringBuilder()
            for (n in 0 until minOf(PHRASE, words.size - i)) {
                if (n > 0) parts.append(' ')
                parts.append(words[i + n].value)
                if (forms(parts.toString()).any(::listed)) for (k in i..i + n) marked[k] = true
            }
        }
        var i = 0
        while (i < words.size) {
            var end = i
            while (end < words.size && words[end].value.length == 1) end++
            if (end - i >= 3) {
                val joined = words.subList(i, end).joinToString("") { it.value }
                for (from in joined.indices) for (to in joined.length downTo from + 3) if (forms(joined.substring(from, to)).any(::listed)) for (k in i + from until i + to) marked[k] = true
            }
            i = maxOf(end, i + 1)
        }
        val out = StringBuilder(flat)
        var hits = 0
        words.forEachIndexed { at, word -> if (marked[at]) { hits++; for (c in word.range) out.setCharAt(c, '*') } }
        var secrets = 0
        var result = out.toString()
        if (personal) for (pattern in Personal) result = pattern.replace(result) { secrets++; "*".repeat(it.value.length.coerceAtMost(12)) }
        return Filtered(result, hits, secrets)
    }

    private fun listed(text: String): Boolean = text.length >= 3 && number(MessageDigest.getInstance("SHA-256").digest("absent-filter:$text".toByteArray()), 0) in known

    private fun forms(text: String): Set<String> {
        val lower = text.lowercase()
        val plain = Normalizer.normalize(lower, Normalizer.Form.NFD).replace(Marks, "")
        return listOf(lower, plain, buildString { for (c in plain) append(Swaps[c] ?: c) }).flatMapTo(LinkedHashSet()) { form ->
            listOf(form, Runs.replace(form) { it.value.take(2) }, Runs.replace(form) { it.value.take(1) })
        }
    }

    companion object {
        private const val HASH = 6
        private const val PHRASE = 4
        private val Word = Regex("[\\p{L}\\p{M}\\p{N}@$!]+")
        private val Marks = Regex("\\p{M}+")
        private val Runs = Regex("(.)\\1{2,}")
        private val Swaps = mapOf('0' to 'o', '1' to 'i', '3' to 'e', '4' to 'a', '5' to 's', '7' to 't', '@' to 'a', '$' to 's', '!' to 'i')
        private val Personal = listOf(
            Regex("[\\w.+-]{1,64}@[\\w-]{1,63}(\\.[\\w-]{2,24}){1,4}"),
            Regex("(?<![\\d.])(?:\\d[ -]?){13,19}(?![\\d.])"),
            Regex("(?<![\\d.])\\+?\\(?\\d{2,4}\\)?[ .-]?\\d{3}[ .-]?\\d{4}(?![\\d.])"),
            Regex("(?i)(?<=(password|passcode|passwort|contraseña)\\s{0,3}[:=]\\s{0,3})\\S{3,64}"),
            Regex("(?<![\\w])(?:sk|pk|ghp|gho|AIza)[-_A-Za-z0-9]{16,128}"),
        )

        fun tidy(text: String): String = buildString(text.length) {
            for (c in text) when {
                c == '\n' || c == '\t' -> append(c)
                c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() && c != '\u200d' || c in '\ufff0'..'\uffff' -> Unit
                else -> append(c)
            }
        }

        private fun number(bytes: ByteArray, at: Int): Long {
            var out = 0L
            for (i in 0 until HASH) out = (out shl 8) or (bytes[at + i].toLong() and 0xFF)
            return out
        }
    }
}
