package dev.vocabcast.mobile;

import io.github.openspacedrepetition.Card;
import io.github.openspacedrepetition.Rating;
import io.github.openspacedrepetition.Scheduler;
import java.time.Instant;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SchedulerTest {
    @Test public void serializesDueInstantAndSchedulesFailedAndSuccessfulRecall() {
        var scheduler = Scheduler.builder().enableFuzzing(false).build();
        var card = Card.builder().build();
        var again = scheduler.reviewCard(card,Rating.AGAIN).card();
        var easy = scheduler.reviewCard(card,Rating.EASY).card();
        assertTrue(easy.getDue().isAfter(again.getDue()));
        assertEquals(easy.getDue(), Card.fromJson(easy.toJson()).getDue());
        assertEquals(again.getDue(), Card.fromJson(again.toJson()).getDue());
        assertTrue(again.getDue().isAfter(Instant.EPOCH));
    }
}
