package com.agenticsystemdesign.planning.desk;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.planning.desk.Labels.Impact;
import com.agenticsystemdesign.planning.desk.Labels.Urgency;
import com.agenticsystemdesign.planning.run.Run;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Whose turn it is, when pressing jobs never stop coming. */
class BacklogTest {

    @Test
    void aQuietJobStillGetsItsTurnWhenUrgentOnesKeepComing() {
        assertThat(firstTurnOfTheQuietJob(1, 1)).as("0 points, and one more for every tick it waits").isEqualTo(11);
        assertThat(firstTurnOfTheQuietJob(1, 9)).as("later when the others pile up, but it comes").isEqualTo(20);
        assertThat(firstTurnOfTheQuietJob(0, 1)).as("without ageing: not in 100 ticks").isEqualTo(-1);
    }

    /** A new job with the highest label arrives before every tick, and each takes this many ticks. */
    private static int firstTurnOfTheQuietJob(int agePerTick, int ticksPerJob) {
        Backlog backlog = new Backlog(agePerTick);
        Map<Job, Integer> ticksUsed = new HashMap<>();
        Job quiet = job("quiet", new Labels(Urgency.WHENEVER, Impact.HOUSEKEEPING));
        backlog.add(quiet, 1);
        for (int tick = 1; tick <= 100; tick++) {
            backlog.add(job("urgent " + tick, new Labels(Urgency.NOW, Impact.SAFETY)), tick);
            Job served = backlog.pick(tick).orElseThrow().job();
            if (served == quiet) {
                return tick;
            }
            if (ticksUsed.merge(served, 1, Integer::sum) == ticksPerJob) {
                served.handOver("over");
            }
        }
        return -1;
    }

    private static Job job(String id, Labels labels) {
        return new Job(id, id, null, labels, new Run(id, 1, 1), 2);
    }
}
