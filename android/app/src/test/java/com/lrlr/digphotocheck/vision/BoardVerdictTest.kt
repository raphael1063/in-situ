package com.lrlr.digphotocheck.vision

import com.lrlr.digphotocheck.vision.BoardReader.Verdict
import org.junit.Assert.assertEquals
import org.junit.Test

/** Cases taken from ML Kit reads of archive photos (accuracy experiment). */
class BoardVerdictTest {
    private fun v(ctx: String, vararg lines: String) = BoardReader.verdict(lines.toList(), ctx).first
    @Test fun fuzzyLabelMatches() {
        assertEquals(Verdict.MATCH, v("Locus 12", "27 Jaly Zo26", "Tiz9", "Locus I2", "Detal Fhoto"))
        assertEquals(Verdict.MATCH, v("Locus 10", "Locus lO"))
        assertEquals(Verdict.MATCH, v("Locus 3", "NKDY", "Locus", "3"))
        assertEquals(Verdict.MATCH, v("Feat. 29876", "FEA l29, 876]"))
    }
    @Test fun dateIsNotAConflict() = assertEquals(Verdict.NOT_SEEN, v("Locus 7", "283u ly do26", "SPECIALF|ND8", "LocUs DETAIL PHOTO"))
    @Test fun droppedDigitIsNotAConflict() = assertEquals(Verdict.NOT_SEEN, v("Locus 21", "4 July 2019", "Locus 2", "Special Find*22"))
    @Test fun otherLocusIsAConflict() = assertEquals(Verdict.MISMATCH, v("Locus 7", "Locus 5", "SF44"))
    @Test fun nearNumberIsAConflict() {
        assertEquals(Verdict.MISMATCH, v("Feat. 30019", "lo- 25", "F#(3i009>"))
        assertEquals(Verdict.MISMATCH, v("Wall 30884", "F.30894"))
    }
    @Test fun nothing() = assertEquals(Verdict.NOTHING, v("Locus 7"))
}

class BoardVerdictLookalikeTest {
    private fun v(ctx: String, vararg lines: String) = BoardReader.verdict(lines.toList(), ctx).first
    @Test fun lookalikeLettersAreNotAConflict() {
        assertEquals(Verdict.NOT_SEEN, v("Locus 46", "20 Julų 203", "LOcUs4o"))
        assertEquals(Verdict.NOT_SEEN, v("Locus 7", "LocUsDETA|L PHOT"))
    }
}
