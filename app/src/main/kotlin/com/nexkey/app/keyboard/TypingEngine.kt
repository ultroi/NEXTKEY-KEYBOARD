package com.nexkey.app.keyboard

import java.io.BufferedReader
import java.util.Locale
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
    private val maxContexts = 3000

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

    private fun insertIntoTrie(word: String) {
        var node = root

        for (char in word) {
            node = node.children.getOrPut(char) { TrieNode() }

            if (word !in node.topWords) {
                if (node.topWords.size < topWordsPerPrefix) {
                    node.topWords.add(word)
                } else {
                    val lowest = node.topWords.lastOrNull()
                    if (lowest == null || score(word) > score(lowest)) {
                        node.topWords.removeAt(node.topWords.lastIndex)
                        node.topWords.add(word)
                    }
                }

                node.topWords.sortByDescending { score(it) }
            }
        }

        node.terminalWord = word
    }

    /**
     * Re-rank this word along its path after personal learning changes its score.
     */
    private fun refreshWordInTrie(word: String) {
        var node = root
        val path = ArrayList<TrieNode>()

        for (char in word) {
            node = node.children[char] ?: return
            path.add(node)
        }

        path.forEach { current ->
            current.topWords.remove(word)
            if (current.topWords.size < topWordsPerPrefix) {
                current.topWords.add(word)
            } else {
                val lowest = current.topWords.lastOrNull()
                if (lowest == null || score(word) > score(lowest)) {
                    current.topWords.removeAt(current.topWords.lastIndex)
                    current.topWords.add(word)
                }
            }
            current.topWords.sortByDescending { score(it) }
        }
    }

    private fun removeFromTrie(word: String) {
        var node = root
        for (char in word) {
            node = node.children[char] ?: return
            node.topWords.remove(word)
        }
        node.terminalWord = null
        swipeWords.remove(word)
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

        correction(typed)?.let(results::add)

        candidates.forEach { candidate ->
            results.add(matchCase(typed, candidate))
        }

        return results.take(3)
    }

    // --------------------------------------------------
    // Autocorrect: Trie-pruned Levenshtein search
    // --------------------------------------------------

    fun correction(typed: String): String? {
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
        val maxVisitedNodes = 12000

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
    // Basic glide decoder
    // --------------------------------------------------

    /**
     * The UI supplies the keys crossed by the finger, including the keys in
     * between. A word matches when it starts and ends where the swipe did and
     * its letters appear in order along the path. Longer and more frequent
     * words rank higher. This is not a geometric gesture decoder.
     */
    fun suggestSwipe(path: String): String? {
        val keys = collapse(normalized(path).filter { it.isLetter() })
        if (keys.length < 2) return null

        var best: String? = null
        var bestScore = 0.0

        for (word in swipeWords) {
            if (word.length < 2 || word.first() != keys.first()) continue

            val letters = collapse(word.filter { it.isLetter() })
            if (letters.isEmpty() || letters.last() != keys.last()) continue

            var position = 0
            for (key in keys) {
                if (position < letters.length && letters[position] == key) position++
            }
            if (position < letters.length) continue

            val rank = score(word) + letters.length * 1500.0
            if (best == null || rank > bestScore) {
                best = word
                bestScore = rank
            }
        }

        return best
    }

    /** "hello" -> "helo": swipe mein double letter alag nahi dikhta. */
    private fun collapse(text: String): String = buildString {
        for (char in text) if (isEmpty() || last() != char) append(char)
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

        // Memory ki seema: bahut zyada naye context nahi jodte.
        if (previousWord !in bigrams && bigrams.size >= maxContexts) return
        val bigram = bigrams.getOrPut(previousWord) { HashMap() }
        bigram[lower] = ((bigram[lower] ?: 0) + 1).coerceAtMost(100000)

        val previousPreviousWord = previousPrevious?.let(::normalized)
        if (previousPreviousWord != null && validWord(previousPreviousWord)) {
            val contextKey = "$previousPreviousWord\u0001$previousWord"
            if (contextKey !in trigrams && trigrams.size >= maxContexts) return
            val trigram = trigrams.getOrPut(contextKey) { HashMap() }
            trigram[lower] = ((trigram[lower] ?: 0) + 1).coerceAtMost(100000)
        }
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
            .take(2000)
            .forEach { (word, count) ->
                append("w $word $count\n")
            }

        bigrams.entries
            .take(1000)
            .forEach { (previous, map) ->
                map.entries
                    .sortedByDescending { it.value }
                    .take(5)
                    .forEach { (word, count) ->
                        append("b $previous $word $count\n")
                    }
            }

        trigrams.entries
            .take(1000)
            .forEach { (context, map) ->
                val words = context.split('\u0001')
                if (words.size == 2) {
                    map.entries
                        .sortedByDescending { it.value }
                        .take(5)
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

        // Poora trie dobara banane se keyboard atak jaata, sirf ye words badlo.
        words.forEach { word ->
            if (word in frequency) refreshWordInTrie(word) else removeFromTrie(word)
        }
    }
}
