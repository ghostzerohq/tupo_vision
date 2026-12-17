package com.keonyrus.tupovision

/** Only a bounded set of observed transcriptions, at the beginning of an utterance. */
internal object WakePhrase {
  private val prefix = Regex(
      """^(?:hey|hay|a|ay|hi|okay|ok)\s+(?:freya|freyja|freia|fraya|freja|freyah|frey\s+a|frey\s+uh|fray\s+a)\b[\s,.:!?-]*""",
      RegexOption.IGNORE_CASE)
  fun command(text: String): String? {
    val heard = text.trim()
    val match = prefix.find(heard) ?: return null
    return heard.substring(match.range.last + 1).trim()
  }
}
