package com.lrlr.digphotocheck.data

import com.lrlr.digphotocheck.check.Framing
import com.lrlr.digphotocheck.ui.openItems
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Register rules a field recorder relies on: numbering, review state, persistence and project rules. */
class RegisterLogicTest {
    private fun rec(shot: Int, ctx: String = "1012", type: String = "mid", checks: List<CheckResult> = emptyList(),
                    decision: Decision = Decision.NONE, prefix: String = "", human: Map<String, String> = emptyMap()) =
        PhotoRecord("id$shot$prefix", "f$shot.jpg", "pottery", "Site", 1000L + shot, false, RecordState.DONE, decision, checks,
            context = ctx, shot = shot, shotType = type, shotPrefix = prefix, human = human)
    private val warn = CheckResult("scale", "Scale", CheckStatus.WARN, "Scale not confirmed", source = CheckSource.NANO)

    @Test fun labels() {
        assertEquals("0007", shotLabel("", 7)); assertEquals("B-0012", shotLabel("B", 12))
        assertEquals("N", compass8(0)); assertEquals("NE", compass8(45)); assertEquals("N", compass8(350)); assertEquals("—", compass8(-1))
    }

    @Test fun reviewStateFollowsAnswersAndDecisions() {
        assertTrue(rec(1, checks = listOf(warn)).needsReview)
        assertFalse(rec(1, checks = listOf(warn), human = mapOf("scale" to "wrong")).needsReview)
        assertFalse(rec(1, checks = listOf(warn), decision = Decision.VOID).needsReview)
        assertFalse(rec(1, checks = listOf(warn), decision = Decision.KEPT).needsReview)
    }

    @Test fun recordSurvivesJsonRoundTrip() {
        val r = rec(3, checks = listOf(warn), prefix = "A", human = mapOf("scale" to "right"))
            .copy(decision = Decision.VOID, voidReason = "finger", imageDeleted = true, bearing = 271, caption = "pit \"A\"")
        val back = PhotoRecord.fromJson(JSONObject(r.toJson().toString()))
        assertEquals(r.copy(findBoxes = back.findBoxes), back)
    }

    @Test fun oldRecordsWithoutNewFieldsStillLoad() {
        val o = JSONObject("""{"id":"x","file":"x.jpg","type":"pottery","site":"S","createdAt":1,"state":"DONE","decision":"KEPT","checks":[]}""")
        val r = PhotoRecord.fromJson(o)
        assertEquals(Decision.KEPT, r.decision); assertEquals(emptyMap<String, String>(), r.human); assertFalse(r.imageDeleted)
    }

    @Test fun beforeMovingOnFindsGapsDuplicatesAndOpenWarnings() {
        val rows = listOf(rec(1, type = "pre"), rec(2, checks = listOf(warn)), rec(4, type = "post"), rec(4, type = "mid").copy(id = "dup"))
        val items = openItems("1012", rows)
        assertTrue(items.any { it.title.startsWith("Missing shot numbers") && "0003" in it.title })
        assertTrue(items.any { it.title.contains("used twice") })
        assertTrue(items.any { it.record?.shot == 2 })
    }

    @Test fun voidShotsKeepNumberingButNotCoverage() {
        val rows = listOf(rec(1, type = "pre"), rec(2, type = "mid", decision = Decision.VOID), rec(3, type = "post"))
        val items = openItems("1012", rows)
        assertFalse(items.any { it.title.startsWith("Missing shot numbers") })
        assertTrue(items.any { it.title.contains("mid-ex") })
    }

    @Test fun projectRulesFromGuideJson() {
        val p = ProjectRules.fromJson(JSONObject("""{"shotPrefix":"B","shots":{"find":{"north":"required"},"working":{"scale":"off"}}}"""))
        assertEquals("B", p.shotPrefix)
        assertEquals(Need.REQUIRED, p.rule("find").north)
        assertEquals(Need.REQUIRED, p.rule("find").scale) // unspecified keys keep the default
        assertEquals(Need.OFF, p.rule("working").scale)
        assertEquals(p.rule("find"), ProjectRules.fromJson(p.toJson()).rule("find"))
    }

    @Test fun framingFromBoxes() {
        assertEquals(Framing.UNCLEAR, Framing.of(null))
        assertEquals(Framing.CUT, Framing.of(listOf(intArrayOf(0, 100, 400, 500))))
        assertEquals(Framing.OK, Framing.of(listOf(intArrayOf(200, 200, 800, 800))))
        assertEquals(Framing.ADD_MARGIN, Framing.of(listOf(intArrayOf(20, 200, 800, 800))))
    }
}
