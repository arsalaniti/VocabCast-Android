package dev.vocabcast.mobile;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import static org.junit.Assert.*;

public final class LexiconTest {
    @Test public void filtersAllSixLevelsInclusively() {
        for (int minimum = 0; minimum < Lexicon.LEVELS.size(); minimum++) {
            for (int level = 0; level < Lexicon.LEVELS.size(); level++) {
                assertEquals(level >= minimum, Lexicon.passes(Lexicon.LEVELS.get(level), minimum, false));
            }
            assertTrue(Lexicon.passes("Unknown",minimum,true));
            assertFalse(Lexicon.passes("Unknown",minimum,false));
        }
    }

    @Test public void keepsOriginalSubtitleAndTimestamp() {
        var lines = Lexicon.parse("WEBVTT\n\n00:01:22.500 --> 00:01:24.000\n<i>Work out</i> the issue.\n\n"
                + "2\n01:03:15,120 --> 01:03:23,000\nThat makes sense.");
        assertEquals(List.of(new Lexicon.Line("Work out the issue.",82_500),
                new Lexicon.Line("That makes sense.",3_795_120)), lines);
        assertEquals(-1,Lexicon.parse("Real context.").get(0).millis());
    }

    @Test public void normalizesAndDeduplicatesWithoutMergingPhrases() throws Exception {
        var lexicon = new Lexicon(bytes("work,verb,A2\nwork out,verb,B1\nsignificant,adj,B2"),
                bytes(""), bytes("{\"work out\":{\"persian\":\"حل کردن\"},"
                + "\"significant\":{\"persian\":\"قابل توجه\"}}"), bytes("{\"entries\":{}}"));
        var words = lexicon.extract(Lexicon.parse("They worked out a significant issue. Significant gains."));
        var phrase = words.stream().filter(w -> w.word().equals("work out")).findFirst().orElseThrow();
        var significant = words.stream().filter(w -> w.word().equals("significant")).toList();
        assertEquals("حل کردن",phrase.persian());
        assertEquals("B1",phrase.level());
        assertEquals(1,significant.size());
        assertEquals(2,significant.get(0).frequency());
    }

    @Test public void separatesCluedSensesAndFlagsUnresolvedContexts() throws Exception {
        var lexicon = new Lexicon(bytes("bank,noun,B1"),bytes(""),bytes("{}"),
                bytes("{\"entries\":{\"bank_finance\":{\"item\":\"bank\",\"persian\":\"بانک\",\"require_context\":[\"money\"]},"
                        + "\"bank_river\":{\"item\":\"bank\",\"persian\":\"کناره\",\"require_context\":[\"river\"]}}}"));
        var words = lexicon.extract(Lexicon.parse("Money at the bank. The river bank. Look at the bank."));
        var banks = words.stream().filter(w -> w.word().equals("bank")).toList();
        assertEquals(3,banks.size());
        assertEquals(2,banks.stream().filter(Lexicon.Candidate::ready).count());
        assertEquals(1,banks.stream().filter(Lexicon.Candidate::ambiguous).count());
    }

    private static ByteArrayInputStream bytes(String text) {
        return new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8));
    }
}
