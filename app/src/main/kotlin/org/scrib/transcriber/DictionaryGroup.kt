package org.scrib.transcriber

internal data class DictionaryGroup(
    val header: String?,
    val lines: List<String>,
    val enabled: Boolean = true,
) {
    val title: String?
        get() = header?.let(::groupTitle)

    val ruleCount: Int
        get() = lines.count(::isRule)

    companion object {
        private val heading = Regex("""# --- (.+?) ---""")
        private const val DISABLED = "# @scrib-group-disabled"
        private const val STORED_RULE = "# @scrib-disabled-rule "

        private fun groupTitle(line: String): String? =
            heading.matchEntire(line.trim())?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }

        internal fun isRule(line: String): Boolean {
            val trimmed = line.trim()
            return trimmed.isNotEmpty() && !trimmed.startsWith("#") &&
                trimmed.substringBefore('=').isNotBlank()
        }

        fun named(title: String): DictionaryGroup = DictionaryGroup(
            header = "# --- ${title.trim()} ---",
            lines = listOf(""),
        )

        fun parse(text: String): List<DictionaryGroup> = buildList {
            var header: String? = null
            var body = mutableListOf<String>()

            fun flush() {
                val disabled = body.firstOrNull()?.trim() == DISABLED
                val lines = if (disabled) {
                    body.drop(1).map { it.removePrefix(STORED_RULE) }
                } else {
                    body
                }
                add(DictionaryGroup(header, lines, enabled = !disabled))
            }

            for (line in text.lines()) {
                if (groupTitle(line) != null) {
                    flush()
                    header = line
                    body = mutableListOf()
                } else {
                    body.add(line)
                }
            }
            flush()
        }

        fun format(groups: List<DictionaryGroup>): String = buildList {
            for (group in groups) {
                group.header?.let { add(it) }
                if (group.enabled) {
                    addAll(group.lines)
                } else {
                    add(DISABLED)
                    for (line in group.lines) {
                        // Old Scrib versions ignore these comments instead of re-enabling rules.
                        add(if (isRule(line) || line.startsWith(STORED_RULE) ||
                            groupTitle(line) != null
                        ) {
                            STORED_RULE + line
                        } else {
                            line
                        })
                    }
                }
            }
        }.joinToString("\n")

        fun activeLines(text: String): List<String> {
            // Keep the legacy path for plain files and dictionaries without disabled groups.
            val lines = text.lines()
            if (lines.none { it.trim() == DISABLED }) return lines
            return parse(text).filter { it.enabled }.flatMap { it.lines }
        }
    }
}
