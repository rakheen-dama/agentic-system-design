package com.agenticsystemdesign.goalmonitoring.goal;

import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What {@link RotaProbe} found in one rota. Only the probe can make one, and only a measurement can make the
 * {@link Proof} that closes a goal. So there is no way from what an agent says to "done" that doesn't go through here.
 */
public final class Measurement {

    private final Rota rota;
    private final Map<Gap, String> gaps;
    private final List<String> brokenPromises;

    Measurement(Rota rota, Map<Gap, String> gaps, List<String> brokenPromises) {
        this.rota = rota;
        this.gaps = Collections.unmodifiableMap(new LinkedHashMap<>(gaps));
        this.brokenPromises = List.copyOf(brokenPromises);
    }

    /** The very rota that was measured. */
    public Rota rota() {
        return rota;
    }

    public List<Gap> gaps() {
        return List.copyOf(gaps.keySet());
    }

    /** The same gaps as sentences, each with the volunteers who could take the shift in one move. */
    public List<String> gapTexts() {
        return List.copyOf(gaps.values());
    }

    /** Not gaps: a full rota with a broken promise has no gaps, and still isn't done. Ids of shifts. */
    public List<String> brokenPromises() {
        return brokenPromises;
    }

    public Optional<Proof> proof() {
        return gaps.isEmpty() && brokenPromises.isEmpty() ? Optional.of(new Proof(this)) : Optional.empty();
    }

    /** A rota that was measured and had nothing wrong with it. It carries that rota, so nothing is read again later. */
    public static final class Proof {

        private final Measurement measured;

        private Proof(Measurement measured) {
            this.measured = measured;
        }

        public Measurement measured() {
            return measured;
        }
    }
}
