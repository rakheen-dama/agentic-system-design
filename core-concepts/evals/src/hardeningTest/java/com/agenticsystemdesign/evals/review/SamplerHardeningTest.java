package com.agenticsystemdesign.evals.review;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.evals.review.Sampler.Conversation;
import com.agenticsystemdesign.evals.review.Sampler.Pick;
import com.agenticsystemdesign.evals.review.Sampler.Reason;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Every signalled conversation is reviewed; the random share is reproducible from its seed. */
class SamplerHardeningTest {

    private static List<Conversation> conversations() {
        return IntStream.range(0, 2000).mapToObj(i -> new Conversation("conv-" + i, i % 97 == 0, i % 101 == 0,
                i % 89 == 0)).toList();
    }

    @Test
    void everyFlaggedConversationIsPickedWithItsReasons() {
        List<Pick> picks = Sampler.select(conversations(), 42, 0);
        long signalled = conversations().stream().filter(c -> c.reported() || c.flagged() || c.shadowDiverged())
                .count();
        assertThat(picks).hasSize((int) signalled);
        assertThat(picks).noneMatch(p -> p.reasons().contains(Reason.SAMPLED));
        assertThat(picks.getFirst()).isEqualTo(new Pick("conv-0",
                List.of(Reason.REPORTED, Reason.FLAGGED, Reason.SHADOW_DIVERGED)));
    }

    @Test
    void theSampleIsReproducibleFromTheSeedWhateverTheOrder() {
        List<Pick> a = Sampler.select(conversations(), 42, 5);
        List<Conversation> shuffled = new ArrayList<>(conversations());
        Collections.shuffle(shuffled, new java.util.Random(7));
        List<Pick> b = Sampler.select(shuffled, 42, 5);
        assertThat(b).containsExactlyInAnyOrderElementsOf(a);

        List<Pick> other = Sampler.select(conversations(), 43, 5);
        assertThat(other).isNotEqualTo(a);

        long sampled = a.stream().filter(p -> p.reasons().equals(List.of(Reason.SAMPLED))).count();
        assertThat(sampled).isBetween(60L, 140L);
    }
}
