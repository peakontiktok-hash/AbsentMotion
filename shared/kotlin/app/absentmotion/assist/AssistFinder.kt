package app.absentmotion.assist

import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

class Found(val key: String, val score: Float)

class AssistFinder(bytes: ByteArray) {
    private val size: Int
    private val words = HashMap<String, Int>()
    private val keys: List<String>
    private val rows: ByteArray
    private val scales: FloatArray
    private val places: Array<FloatArray>
    private val extra = LinkedHashMap<String, FloatArray>()

    init {
        val data = ByteBuffer.wrap(bytes)
        require(data.int == MAGIC)
        size = data.short.toInt()
        val wordCount = data.short.toInt() and 0xFFFF
        val keyCount = data.short.toInt() and 0xFFFF
        fun name(): String = ByteArray(data.get().toInt() and 0xFF).also(data::get).toString(Charsets.UTF_8)
        repeat(wordCount) { words[name()] = it }
        keys = List(keyCount) { name() }
        scales = FloatArray(wordCount) { data.float }
        rows = ByteArray(wordCount * size).also(data::get)
        val keyScales = FloatArray(keyCount) { data.float }
        places = Array(keyCount) { i -> FloatArray(size) { data.get() * keyScales[i] } }
    }

    val known: List<String> get() = keys

    fun add(key: String, text: String) { meaning(text)?.let { extra[key] = it } }

    fun find(query: String, limit: Int, accept: (String) -> Boolean = { true }): List<Found> {
        val wanted = meaning(query) ?: return emptyList()
        val out = ArrayList<Found>()
        keys.forEachIndexed { i, key -> if (accept(key)) out += Found(key, dot(wanted, places[i])) }
        for ((key, place) in extra) if (accept(key)) out += Found(key, dot(wanted, place))
        return out.sortedByDescending { it.score }.take(limit)
    }

    fun knows(word: String): Boolean = word.lowercase() in words

    private fun meaning(text: String): FloatArray? {
        val sum = FloatArray(size)
        var any = false
        for (word in Token.findAll(text.lowercase())) {
            val row = words[word.value] ?: near(word.value) ?: continue
            any = true
            for (i in 0 until size) sum[i] += rows[row * size + i] * scales[row]
        }
        val length = sqrt(dot(sum, sum))
        if (!any || length < 1e-5f) return null
        for (i in sum.indices) sum[i] /= length
        return sum
    }

    private fun near(word: String): Int? {
        if (word.length < 4 || word.any { it.isDigit() }) return null
        if (word.length > 4 && word.endsWith("s")) words[word.dropLast(1)]?.let { return it }
        for (i in 0 until word.length - 1) words[word.substring(0, i) + word[i + 1] + word[i] + word.substring(i + 2)]?.let { return it }
        var best: Int? = null
        for ((other, row) in words) if (abs(other.length - word.length) <= 1 && other.length >= 4 && oneApart(word, other) && (best == null || row < best)) best = row
        return best
    }

    private fun oneApart(a: String, b: String): Boolean {
        val (short, long) = if (a.length <= b.length) a to b else b to a
        var i = 0
        while (i < short.length && short[i] == long[i]) i++
        return if (short.length == long.length) short.substring(minOf(i + 1, short.length)) == long.substring(minOf(i + 1, long.length)) else short.substring(i) == long.substring(i + 1)
    }

    private fun dot(a: FloatArray, b: FloatArray): Float {
        var out = 0f
        for (i in a.indices) out += a[i] * b[i]
        return out
    }

    private companion object {
        const val MAGIC = 0x414D4631
        val Token = Regex("[a-z0-9]+")
    }
}
