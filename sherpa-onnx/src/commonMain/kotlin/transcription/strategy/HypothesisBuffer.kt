package transcription.strategy

import transcription.model.TimestampedWord
import kotlin.math.abs
import kotlin.math.min

/**
 * Hypothesis Buffer implementing the Local Agreement algorithm (Longest Common Prefix)
 * with 1-5 word n-gram boundary deduplication for flicker-free streaming transcription.
 */
class HypothesisBuffer {
    private val committedInBuffer = mutableListOf<TimestampedWord>()
    private var buffer = mutableListOf<TimestampedWord>()
    private var new = mutableListOf<TimestampedWord>()

    var lastCommittedTime: Float = 0f

    fun insert(newWords: List<TimestampedWord>, offset: Float) {
        val offsetWords = newWords.map {
            it.copy(start = it.start + offset, end = it.end + offset)
        }

        new = offsetWords.filter { it.start > lastCommittedTime - 0.1f }.toMutableList()

        if (new.isNotEmpty()) {
            val (firstStart, _, _) = new[0]
            if (abs(firstStart - lastCommittedTime) < 1.2f && committedInBuffer.isNotEmpty()) {
                val cn = committedInBuffer.size
                val nn = new.size

                for (i in 1..min(min(cn, nn), 5)) {
                    val committedTail = (1..i).map { j ->
                        committedInBuffer[cn - j].text.lowercase()
                    }.reversed().joinToString(" ")

                    val newHead = (0 until i).joinToString(" ") { j ->
                        new[j].text.lowercase()
                    }

                    if (committedTail == newHead) {
                        repeat(i) { new.removeAt(0) }
                        break
                    }
                }
            }
        }
    }

    fun flush(): List<TimestampedWord> {
        val commit = mutableListOf<TimestampedWord>()

        while (new.isNotEmpty()) {
            val (na, nb, nt) = new[0]
            if (buffer.isEmpty()) break

            if (nt.equals(buffer[0].text, ignoreCase = true)) {
                commit.add(TimestampedWord(na, nb, nt))
                lastCommittedTime = nb
                buffer.removeAt(0)
                new.removeAt(0)
            } else {
                break
            }
        }

        buffer = new.toMutableList()
        new.clear()
        committedInBuffer.addAll(commit)

        return commit
    }

    fun complete(): List<TimestampedWord> {
        val remaining = buffer.toList()
        if (remaining.isNotEmpty()) {
            committedInBuffer.addAll(remaining)
            lastCommittedTime = remaining.last().end
        }
        buffer.clear()
        new.clear()
        return remaining
    }

    fun popCommitted(time: Float) {
        committedInBuffer.removeAll { it.end <= time }
    }

    fun getUncommittedBuffer(): List<TimestampedWord> = buffer.toList()

    fun reset() {
        committedInBuffer.clear()
        buffer.clear()
        new.clear()
        lastCommittedTime = 0f
    }
}
