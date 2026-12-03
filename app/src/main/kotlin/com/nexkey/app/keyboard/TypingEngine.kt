package com.nexkey.app.keyboard

import java.io.BufferedReader
import java.util.Locale
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln

/**
 * Offline typing engine for NEXKEY.
 *
 * Loads a frequency dictionary from assets, builds a Trie for fast prefix lookup,
 * ranks suggestions using word frequency and local context, and keeps an optional
 * on-device personal vocabulary.
 *
 * This is a lightweight dictionary engine, not a neural language model or a
 * production-grade geometric swipe decoder.
 */
class TypingEngine {

    private class TrieNode {
        val children = HashMap<Char, TrieNode>()
        val topWords = ArrayList<String>()
        var terminalWord: String? = null
    }

    private val frequency = HashMap<String, Int>()
    private val learned = HashMap<String, Int>()
    private val bigrams = HashMap<String, HashMap<String, Int>>()
    private val trigrams = HashMap<String, HashMap<String, Int>>()

    private var root = TrieNode()
    private var swipeWords = ArrayList<String>()

    private val topWordsPerPrefix = 16

    // Memory aur export ki limits ek hi hain, taaki restart par kuch na khoye.
    private val maxContexts = 1000
    private val maxWordsPerContext = 5
    private val maxLearnedWords = 2000

    // Har keystroke par chalne wali correction search ka chhota budget.
    private val suggestionNodeBudget = 3000

    private val fixes = mapOf(
        "teh" to "the",
        "helo" to "hello",
        "helllo" to "hello",
        "adn" to "and",
        "dont" to "don't",
        "cant" to "can't",
        "wont" to "won't",
        "im" to "I'm",
        "i" to "I",
        "thier" to "their",
        "recieve" to "receive",
        "becuase" to "because",
        "definately" to "definitely"
    )

    private val baseWords = """
        the be to of and a in that have it for not on with he as you do at
        this but his by from they we say her she or an will my one all would
        there their what so up out if about who get which go me when make can
        like time no just him know take people into year your good some could
        them see other than then now look only come its over think also back
        after use two how our work first well way even new want because any
        these give day most us is are was were been has had did said hello
        thanks thank please sorry yes okay no maybe maybe please never
    """.trimIndent().split(Regex("\\s+"))

    init {
        baseWords.forEachIndexed { index, word ->
            frequency[word] = baseWords.size - index
        }
        rebuildTrie()
    }

    private fun normalized(word: String): String =
        word.lowercase(Locale.ROOT)

    private fun validWord(word: String): Boolean =
        word.length in 2..40 &&
            word.all { it.isLetter() || it == '\'' }

    private fun score(word: String): Double {
        val frequencyScore = ln((frequency[word] ?: 0).toDouble() + 1.0) * 1000.0
        val personalScore = (learned[word] ?: 0) * 120.0
        return frequencyScore + personalScore
    }

    private fun known(word: String): Boolean =
        word in frequency || word in learned

    // --------------------------------------------------
    // External dictionary loading
    // --------------------------------------------------

    /**
     * Dictionary asset format: one word and its integer frequency per line:
     * "hello 123456"
     */
    fun loadDictionary(reader: BufferedReader) {
        reader.forEachLine { line ->
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) {
                return@forEachLine
            }

            val parts = trimmed.split(Regex("\\s+"), limit = 2)
            val word = normalized(parts[0])
            val count = parts.getOrNull(1)?.toIntOrNull() ?: 1

            if (validWord(word)) {
                frequency[word] = maxOf(frequency[word] ?: 0, count.coerceAtLeast(1))
            }
        }

        rebuildTrie()
    }

    // --------------------------------------------------
    // Trie
    // --------------------------------------------------

    private fun rebuildTrie() {
        root = TrieNode()

        // Insert high-frequency words first, so each prefix node can keep its
        // best candidates without repeatedly sorting the entire dictionary.
        val sortedWords = (frequency.keys + learned.keys)
            .distinct()
            .sortedByDescending { score(it) }

        sortedWords.forEach { insertIntoTrie(it) }

        swipeWords = ArrayList(sortedWords)
    }

    /** Is node ke topWords mein word daalta hai agar wo top-N mein aata hai. */
    private fun offer(node: TrieNode, word: String) {
        if (word in node.topWords) return
        if (node.topWords.size < topWordsPerPrefix) {
            node.topWords.add(word)
        } else {
            val lowest = node.topWords.last()
            if (score(word) <= score(lowest)) return
            node.topWords.removeAt(node.topWords.lastIndex)
            node.topWords.add(word)
        }
        node.topWords.sortByDescending { score(it) }
    }

    private fun insertIntoTrie(word: String) {
        var node = root
        // Root bhi: khali prefix par common words ka fallback yahin se aata hai.
        offer(node, word)

        for (char in word) {
            node = node.children.getOrPut(char) { TrieNode() }
            offer(node, word)
        }

        node.terminalWord = word
    }

    /** Root se word tak ke nodes (root shamil), ya null agar word trie mein nahi. */
    private fun pathNodes(word: String): List<TrieNode>? {
        val nodes = ArrayList<TrieNode>(word.length + 1)
        var node = root
        nodes.add(node)
        for (char in word) {
            node = node.children[char] ?: return null
            nodes.add(node)
        }
        return nodes
    }

    /**
     * Re-rank this word along its path after personal learning changes its score.
     */
    private fun refreshWordInTrie(word: String) {
        pathNodes(word)?.forEach { node ->
            node.topWords.remove(word)
            offer(node, word)
        }
    }

    /**
     * Node ki topWords dobara banata hai: apna word + bachon ki topWords mein se best.
     * Bache pehle theek ho chuke hone chahiye (neeche se upar ka order).
     */
    private fun recomputeTop(node: TrieNode) {
        val pool = LinkedHashSet<String>()
        node.terminalWord?.let { pool.add(it) }
        node.children.values.forEach { pool.addAll(it.topWords) }
        node.topWords.clear()
        node.topWords.addAll(pool.sortedByDescending { score(it) }.take(topWordsPerPrefix))
    }

    private fun prefixCandidates(prefix: String): List<String> {
        var node = root

        for (char in prefix) {
            node = node.children[char] ?: return emptyList()
        }

        return node.topWords
    }

    // --------------------------------------------------
    // Suggestions and contextual predictions
    // --------------------------------------------------

    fun suggest(
        typed: String,
        previous: String?,
        previousPrevious: String? = null
    ): List<String> {
        val lower = normalized(typed)
        val previousWord = previous?.let(::normalized)
        val previousPreviousWord = previousPrevious?.let(::normalized)

        if (lower.isEmpty()) {
            val predictions = LinkedHashSet<String>()

            if (previousWord != null && previousPreviousWord != null) {
                val contextKey = "$previousPreviousWord\u0001$previousWord"
                trigrams[contextKey]
                    ?.entries
                    ?.sortedByDescending { it.value }
                    ?.forEach { predictions.add(it.key) }
            }

            if (previousWord != null) {
                bigrams[previousWord]
                    ?.entries
                    ?.sortedByDescending { it.value }
                    ?.forEach { predictions.add(it.key) }
            }

            // The fallback is a small list of common words, not a trained
            // language-model prediction.
            prefixCandidates("").forEach { predictions.add(it) }

            return predictions.take(3)
        }

        val previousContext = previousWord?.let { bigrams[it].orEmpty() }.orEmpty()
        val contextKey = if (previousWord != null && previousPreviousWord != null) {
            "$previousPreviousWord\u0001$previousWord"
        } else {
            null
        }
        val trigramContext = contextKey?.let { trigrams[it].orEmpty() }.orEmpty()

        val candidates = prefixCandidates(lower)
            .sortedByDescending { candidate ->
                score(candidate) +
                    (previousContext[candidate] ?: 0) * 1200.0 +
                    (trigramContext[candidate] ?: 0) * 2400.0
            }

        val results = LinkedHashSet<String>()
        results.add(typed)

        // Jo typed hai agar kisi word ka prefix hai to abhi typo nahi maante;
        // baaki case mein sasta (chhote budget wala) search.
        if (candidates.isEmpty() || lower in fixes) {
            correction(typed, suggestionNodeBudget)?.let(results::add)
        }

        candidates.forEach { candidate ->
            results.add(matchCase(typed, candidate))
        }

        return results.take(3)
    }

    // --------------------------------------------------
    // Autocorrect: Trie-pruned Levenshtein search
    // --------------------------------------------------

    fun correction(typed: String, maxVisitedNodes: Int = 12000): String? {
        val lower = normalized(typed)

        fixes[lower]?.let { fixed ->
            return matchCase(typed, fixed).takeIf { it != typed }
        }

        // Do not aggressively rewrite short words, known words, or names.
        if (lower.length < 4 || known(lower) || typed.any { it.isUpperCase() }) {
            return null
        }

        val maxDistance = if (lower.length >= 7) 2 else 1
        val initialRow = IntArray(lower.length + 1) { it }
        val matches = ArrayList<Pair<String, Int>>(32)
        var visitedNodes = 0

        fun search(node: TrieNode, previousRow: IntArray) {
            if (visitedNodes >= maxVisitedNodes) return

            node.children.forEach { (char, child) ->
                if (visitedNodes >= maxVisitedNodes) return

                visitedNodes++
                val currentRow = IntArray(lower.length + 1)
                currentRow[0] = previousRow[0] + 1

                for (column in 1..lower.length) {
                    val insertion = currentRow[column - 1] + 1
                    val deletion = previousRow[column] + 1
                    val substitution = previousRow[column - 1] +
                        if (lower[column - 1] == char) 0 else 1

                    currentRow[column] = minOf(insertion, deletion, substitution)
                }

                if (currentRow[lower.length] <= maxDistance) {
                    child.terminalWord?.let { matches.add(it to currentRow[lower.length]) }
                }

                if ((currentRow.minOrNull() ?: Int.MAX_VALUE) <= maxDistance) {
                    search(child, currentRow)
                }
            }
        }

        search(root, initialRow)

        // Pehle kam galti wala word, phir zyada common word.
        return matches
            .minWithOrNull(
                compareBy<Pair<String, Int>> { it.second }
                    .thenByDescending { score(it.first) }
            )
            ?.let { matchCase(typed, it.first) }
    }

    // --------------------------------------------------
    // Glide decoder (geometric)
    // --------------------------------------------------

    /** Ek letter key ka center, screen pixels mein. */
    class GlideKey(val letter: Char, val x: Float, val y: Float)

    // Tuning. Saari doori "key width" ki ikai mein hai, isliye screen size se bandhi nahi.
    internal var glideSamples = 32
    internal var glideLmWeight = 0.05
    internal var glideContextWeight = 0.25
    internal var glideCoverWeight = 0.5
    internal var glideCoverSlack = 0.55
    internal var glideLengthWeight = 0.3

    /**
     * Finger ke asli path ko har candidate word ke "ideal path" se match karta hai
     * (word ke letters ke key centers ko jodne wali line). Dono ko barabar doori ke
     * points par resample karke average doori nikalti hai, phir:
     *  - jo letters path ke paas se nahi guzre un par penalty,
     *  - path aur ideal path ki lambai ka farq,
     *  - word ki frequency, personal learning aur pichhle words ka context (bonus).
     *
     * [points] = x0,y0,x1,y1,... screen pixels. Sabse achha word pehle.
     */
    fun suggestSwipe(
        points: FloatArray,
        keys: List<GlideKey>,
        keyWidth: Float,
        previous: String? = null,
        previousPrevious: String? = null,
        limit: Int = 3
    ): List<String> {
        if (points.size < 4 || keyWidth <= 0f || keys.isEmpty()) return emptyList()

        val kw = keyWidth.toDouble()
        val cx = DoubleArray(26)
        val cy = DoubleArray(26)
        val has = BooleanArray(26)
        for (key in keys) {
            val i = key.letter - 'a'
            if (i in 0..25) {
                cx[i] = key.x / kw
                cy[i] = key.y / kw
                has[i] = true
            }
        }

        val count = points.size / 2
        val ux = DoubleArray(count) { points[2 * it] / kw }
        val uy = DoubleArray(count) { points[2 * it + 1] / kw }
        val userLen = pathLength(ux, uy, count)
        if (userLen < 1.0) return emptyList() // tap ya bahut chhoti harkat

        val samples = glideSamples
        val sx = DoubleArray(samples)
        val sy = DoubleArray(samples)
        resample(ux, uy, count, samples, sx, sy)

        val previousWord = previous?.let(::normalized)
        val previousContext = previousWord?.let { bigrams[it] }
        val trigramContext = if (previousWord != null && previousPrevious != null) {
            trigrams["${normalized(previousPrevious)}\u0001$previousWord"]
        } else {
            null
        }

        val maxLetters = 48
        val tx = DoubleArray(maxLetters)
        val ty = DoubleArray(maxLetters)
        val letterIndex = IntArray(maxLetters)
        val rx = DoubleArray(samples)
        val ry = DoubleArray(samples)

        val bestWords = ArrayList<String>(limit + 1)
        val bestCosts = ArrayList<Double>(limit + 1)

        // Pehle tight, phir loose: start/end key ke aas-paas ke candidates.
        for (radius in doubleArrayOf(1.35, 2.2)) {
            for (word in swipeWords) {
                if (word.length < 2 || word.length > maxLetters) continue

                val first = word[0] - 'a'
                if (first !in 0..25 || !has[first] ||
                    hypot(cx[first] - ux[0], cy[first] - uy[0]) > radius
                ) continue

                // Word ke collapsed letters ke key centers.
                var m = 0
                var valid = true
                var previousChar = ' '
                for (char in word) {
                    if (char == '\'') continue
                    if (char !in 'a'..'z') { valid = false; break }
                    if (char == previousChar) continue
                    previousChar = char
                    val index = char - 'a'
                    if (!has[index] || m >= maxLetters) { valid = false; break }
                    tx[m] = cx[index]
                    ty[m] = cy[index]
                    letterIndex[m] = index
                    m++
                }
                if (!valid || m < 2) continue

                val last = letterIndex[m - 1]
                if (hypot(cx[last] - ux[count - 1], cy[last] - uy[count - 1]) > radius) continue

                val idealLen = pathLength(tx, ty, m)
                val ratio = idealLen / userLen
                if (ratio < 0.3 || ratio > 2.2) continue

                resample(tx, ty, m, samples, rx, ry)
                var distance = 0.0
                for (i in 0 until samples) distance += hypot(sx[i] - rx[i], sy[i] - ry[i])
                distance /= samples

                // Jis letter ke paas se path guzra hi nahi, us par penalty.
                var missed = 0.0
                for (j in 0 until m) {
                    var nearest = Double.MAX_VALUE
                    for (i in 0 until samples) {
                        val d = hypot(sx[i] - tx[j], sy[i] - ty[j])
                        if (d < nearest) nearest = d
                    }
                    if (nearest > glideCoverSlack) missed += nearest - glideCoverSlack
                }

                val frequencyLog = ln((frequency[word] ?: 0).toDouble() + 1.0) +
                    (learned[word] ?: 0) * 0.12
                val contextLog =
                    ln((previousContext?.get(word) ?: 0).toDouble() + 1.0) +
                        ln((trigramContext?.get(word) ?: 0).toDouble() + 1.0) * 1.5

                val cost = distance +
                    glideCoverWeight * missed +
                    glideLengthWeight * abs(ln(ratio)) -
                    glideLmWeight * frequencyLog -
                    glideContextWeight * glideLmWeight * contextLog

                // Chhoti sorted list: sabse kam cost pehle.
                var position = bestCosts.size
                while (position > 0 && bestCosts[position - 1] > cost) position--
                if (position < limit) {
                    bestWords.add(position, word)
                    bestCosts.add(position, cost)
                    if (bestWords.size > limit) {
                        bestWords.removeAt(limit)
                        bestCosts.removeAt(limit)
                    }
                }
            }
            if (bestWords.isNotEmpty()) break
        }

        return bestWords
    }

    private fun pathLength(xs: DoubleArray, ys: DoubleArray, count: Int): Double {
        var total = 0.0
        for (i in 1 until count) total += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        return total
    }

    /** Path ko barabar arc-length ke [n] points mein badalta hai. */
    private fun resample(
        xs: DoubleArray, ys: DoubleArray, count: Int,
        n: Int, outX: DoubleArray, outY: DoubleArray
    ) {
        val total = pathLength(xs, ys, count)
        if (count < 2 || total <= 0.0) {
            for (i in 0 until n) { outX[i] = xs[0]; outY[i] = ys[0] }
            return
        }
        val step = total / (n - 1)
        outX[0] = xs[0]
        outY[0] = ys[0]
        var segment = 1
        var travelled = 0.0
        var segmentLength = hypot(xs[1] - xs[0], ys[1] - ys[0])
        for (k in 1 until n) {
            val target = step * k
            while (segment < count - 1 && travelled + segmentLength < target) {
                travelled += segmentLength
                segment++
                segmentLength = hypot(xs[segment] - xs[segment - 1], ys[segment] - ys[segment - 1])
            }
            val t = if (segmentLength > 0.0) {
                ((target - travelled) / segmentLength).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            outX[k] = xs[segment - 1] + (xs[segment] - xs[segment - 1]) * t
            outY[k] = ys[segment - 1] + (ys[segment] - ys[segment - 1]) * t
        }
    }

    // --------------------------------------------------
    // Personal dictionary and context learning
    // --------------------------------------------------

    fun learn(
        word: String,
        previous: String?,
        previousPrevious: String? = null
    ) {
        val lower = normalized(word)

        if (!validWord(lower)) return

        learned[lower] = ((learned[lower] ?: 0) + 1).coerceAtMost(100000)

        if (lower !in frequency && learned[lower] == 1) {
            insertIntoTrie(lower)
            swipeWords.add(lower)
        } else {
            refreshWordInTrie(lower)
        }

        val previousWord = previous?.let(::normalized) ?: return
        if (!validWord(previousWord)) return

        bump(bigrams, previousWord, lower)

        val previousPreviousWord = previousPrevious?.let(::normalized)
        if (previousPreviousWord != null && validWord(previousPreviousWord)) {
            bump(trigrams, "$previousPreviousWord\u0001$previousWord", lower)
        }
    }

    /**
     * Context ka count badhata hai. Limit poori ho to sabse kam use hua context
     * (ya context ka sabse kam use hua word) hatata hai, naye ko jagah milti hai.
     */
    private fun bump(
        contexts: HashMap<String, HashMap<String, Int>>, context: String, word: String
    ) {
        val next = contexts[context] ?: run {
            if (contexts.size >= maxContexts) {
                contexts.minByOrNull { it.value.values.sum() }?.key
                    ?.let { contexts.remove(it) }
            }
            HashMap<String, Int>().also { contexts[context] = it }
        }
        if (word !in next && next.size >= maxWordsPerContext) {
            next.minByOrNull { it.value }?.key?.let { next.remove(it) }
        }
        next[word] = ((next[word] ?: 0) + 1).coerceAtMost(100000)
    }

    private fun matchCase(typed: String, word: String): String {
        return when {
            typed.isNotEmpty() &&
                typed.all { !it.isLetter() || it.isUpperCase() } ->
                word.uppercase(Locale.ROOT)

            typed.firstOrNull()?.isUpperCase() == true ->
                word.replaceFirstChar { it.uppercaseChar() }

            else -> word
        }
    }

    // --------------------------------------------------
    // Persistence
    // --------------------------------------------------

    fun export(): String = buildString {
        learned.entries
            .sortedByDescending { it.value }
            .take(maxLearnedWords)
            .forEach { (word, count) ->
                append("w $word $count\n")
            }

        // Sabse zyada use hue contexts, map ke arbitrary order mein se nahi.
        bigrams.entries
            .sortedByDescending { it.value.values.sum() }
            .take(maxContexts)
            .forEach { (previous, map) ->
                map.entries
                    .sortedByDescending { it.value }
                    .take(maxWordsPerContext)
                    .forEach { (word, count) ->
                        append("b $previous $word $count\n")
                    }
            }

        trigrams.entries
            .sortedByDescending { it.value.values.sum() }
            .take(maxContexts)
            .forEach { (context, map) ->
                val words = context.split('\u0001')
                if (words.size == 2) {
                    map.entries
                        .sortedByDescending { it.value }
                        .take(maxWordsPerContext)
                        .forEach { (word, count) ->
                            // Exactly five fields: t previousPrevious previous word count
                            append("t ${words[0]} ${words[1]} $word $count\n")
                        }
                }
            }
    }

    fun import(data: String, rebuild: Boolean = true) {
        val importedWords = ArrayList<String>()

        data.lineSequence().forEach { line ->
            val parts = line.trim().split(Regex("\\s+"))
            if (parts.isEmpty()) return@forEach

            when {
                parts.size == 3 && parts[0] == "w" && validWord(parts[1]) -> {
                    learned[parts[1]] = (parts[2].toIntOrNull() ?: 1).coerceAtLeast(1)
                    importedWords.add(parts[1])
                }

                parts.size == 4 && parts[0] == "b" &&
                    validWord(parts[1]) && validWord(parts[2]) -> {
                    val count = (parts[3].toIntOrNull() ?: 1).coerceAtLeast(1)
                    bigrams.getOrPut(parts[1]) { HashMap() }[parts[2]] = count
                }

                parts.size == 5 && parts[0] == "t" &&
                    validWord(parts[1]) && validWord(parts[2]) &&
                    validWord(parts[3]) -> {
                    val count = (parts[4].toIntOrNull() ?: 1).coerceAtLeast(1)
                    val contextKey = "${parts[1]}\u0001${parts[2]}"
                    trigrams.getOrPut(contextKey) { HashMap() }[parts[3]] = count
                }
            }
        }

        if (rebuild) {
            rebuildTrie()
        } else {
            importedWords.distinct().forEach { word ->
                if (word !in frequency) {
                    insertIntoTrie(word)
                    if (word !in swipeWords) swipeWords.add(word)
                } else refreshWordInTrie(word)
            }
        }
    }

    fun clearLearned() {
        val words = learned.keys.toList()
        learned.clear()
        bigrams.clear()
        trigrams.clear()
        if (words.isEmpty()) return

        // Poora trie dobara banane se keyboard atak jaata. Sirf in words ke raste ke
        // nodes dobara banate hain, aur bachon ki topWords se refill karte hain, taaki
        // pehle bahar hue dusre words wapas aa jaayein.
        val depth = HashMap<TrieNode, Int>()
        val dropped = HashSet<String>()
        for (word in words) {
            val path = pathNodes(word) ?: continue
            path.forEachIndexed { index, node -> depth[node] = index }
            if (word !in frequency) {
                path.last().terminalWord = null
                dropped.add(word)
            }
        }
        if (dropped.isNotEmpty()) swipeWords.removeAll(dropped)

        depth.entries
            .sortedByDescending { it.value }
            .forEach { recomputeTop(it.key) }
    }
}