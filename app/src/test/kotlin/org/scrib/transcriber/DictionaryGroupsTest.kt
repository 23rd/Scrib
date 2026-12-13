package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DictionaryGroupsTest {
    @Test
    fun legacyFileSurvivesGroupingWithoutReordering() {
        val raw = "# intro\nalpha=beta\n# --- Terms ---\nbeta=gamma\n" +
            "# just a comment\n# --- Other ---\ngamma=delta\n"
        val groups = DictionaryGroup.parse(raw)
        assertEquals(listOf(null, "Terms", "Other"), groups.map { it.title })
        assertEquals(listOf(1, 1, 1), groups.map { it.ruleCount })
        assertEquals(raw, DictionaryGroup.format(groups))
        assertEquals("delta", Dictionary.applyRules("alpha", raw))
        assertEquals(Dictionary.DEFAULT_RULES, DictionaryGroup.format(DictionaryGroup.parse(Dictionary.DEFAULT_RULES)))
    }

    @Test
    fun switchedOffGroupSkipsOnlyItsRules() {
        val raw = "# --- Work ---\nalpha=beta\nbeta=gamma\n# --- Names ---\nmark=Mark"
        val groups = DictionaryGroup.parse(raw)
        val off = groups.toMutableList().apply { this[1] = this[1].copy(enabled = false) }
        val saved = DictionaryGroup.format(off)
        assertEquals("alpha Mark", Dictionary.applyRules("alpha mark", saved))
        assertEquals("gamma Mark", Dictionary.applyRules("alpha mark", raw))
        assertEquals(off, DictionaryGroup.parse(saved))
        assertTrue(saved.lines().none { it == "alpha=beta" || it == "beta=gamma" })
        assertEquals(raw, DictionaryGroup.format(off.map { it.copy(enabled = true) }))
    }

    @Test
    fun disablingUngroupedFilePreservesTextVerbatim() {
        val group = DictionaryGroup.parse(" first=second\n  filler\n").single()
        val raw = DictionaryGroup.format(listOf(group.copy(enabled = false)))
        assertEquals(group.copy(enabled = false), DictionaryGroup.parse(raw).single())
        assertEquals("first  filler", Dictionary.applyRules("first  filler", raw))
        assertEquals("first second", Dictionary.applyRules("first second", raw))
    }

    @Test
    fun duplicatedTitlesStayIndependentAndGroupsCanBeAdded() {
        val groups = DictionaryGroup.parse("# --- List ---\na=b\n# --- List ---\nc=d")
        val edited = groups.toMutableList().apply {
            this[1] = this[1].copy(enabled = false)
            add(DictionaryGroup.named(" New ").copy(lines = listOf("d=e")))
        }
        val saved = DictionaryGroup.format(edited)
        val restored = DictionaryGroup.parse(saved)
        assertFalse(restored[1].enabled)
        assertTrue(restored[2].enabled)
        assertEquals("New", restored[3].title)
        assertEquals("a e", Dictionary.applyRules("a c", saved))
    }

    @Test
    fun disabledGroupStillSkipsRulesAddedInRawEditor() {
        val raw = "# --- Terms ---\n# @scrib-group-disabled\nfirst=second\n" +
            "# --- Names ---\nalex=Alex"
        assertEquals("first Alex", Dictionary.applyRules("first alex", raw))
        val terms = DictionaryGroup.parse(raw)[1]
        assertEquals(listOf("first=second"), terms.lines)
        assertFalse(terms.enabled)
    }

    @Test
    fun legacyCommentsAndWindowsLineEndingsAreHandled() {
        val raw = "# just a comment\r\none=1\r\n# --- Numbers ---\r\ntwo=2\r\n"
        val groups = DictionaryGroup.parse(raw)
        assertEquals(listOf(1, 1), groups.map { it.ruleCount })
        assertEquals("1 2", Dictionary.applyRules("one two", raw))
        assertEquals(raw.replace("\r\n", "\n"), DictionaryGroup.format(groups))
    }

    @Test
    fun savedEditsAndGroupSwitchesInvalidateCachedPlan() {
        val raw = "# --- Terms ---\nfirst=one\n# --- Names ---\nalex=Alex"
        val sameLength = raw.replace("first=one", "first=new")
        val off = DictionaryGroup.format(DictionaryGroup.parse(sameLength).map {
            if (it.title == "Terms") it.copy(enabled = false) else it
        })
        repeat(2) { assertEquals("one Alex", Dictionary.applyRules("first alex", raw)) }
        assertEquals("new Alex", Dictionary.applyRules("first alex", sameLength))
        repeat(2) { assertEquals("first Alex", Dictionary.applyRules("first alex", off)) }
        assertEquals("one Alex", Dictionary.applyRules("first alex", raw))
    }

    @Test
    fun cachedPlanKeepsLiteralRulesAndSequentialReplacement() {
        val raw = "item name=one\none=two=three\numm\nC++=C plus plus"
        repeat(2) {
            assertEquals(
                "  two=three C plus plus  ",
                Dictionary.applyRules("  ITEM NAME umm C++  ", raw),
            )
        }
    }
}
