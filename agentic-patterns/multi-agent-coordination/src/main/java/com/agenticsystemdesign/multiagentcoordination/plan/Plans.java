package com.agenticsystemdesign.multiagentcoordination.plan;

import com.agenticsystemdesign.multiagentcoordination.mill.Party;
import com.agenticsystemdesign.multiagentcoordination.run.Run;
import com.agenticsystemdesign.multiagentcoordination.run.Runs;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Rules;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;

/**
 * Every plan of this app, by its id. A plan runs on a thread of its own, so that she can write again meanwhile,
 * and ends closed whatever happens. In memory: a restart loses them all.
 */
public final class Plans {

    private static final int AT_ONCE = 4;

    /** Four plans are being made already. */
    public static final class TooManyException extends RuntimeException {
        TooManyException() {
            super(AT_ONCE + " plans are being made: wait until one of them has ended");
        }
    }

    /** Builds a version for one plan: its calls are paid for by this run. */
    public interface Versions {
        Planner of(Version version, Run run, Consumer<String> onTheWay);
    }

    /** One plan, from the letter to its end. {@code end} is null until then. */
    public static final class OnePlan {
        private final String id = "plan-" + UUID.randomUUID();
        private final Version version;
        private final Sheet sheet;
        private final Run run;
        private final Instant began = Instant.now();
        private final List<String> onTheWay = new CopyOnWriteArrayList<>();
        private volatile Ended end;

        private OnePlan(Version version, Sheet sheet, Run run) {
            this.version = version;
            this.sheet = sheet;
            this.run = run;
        }

        public String id() {
            return id;
        }

        public Run run() {
            return run;
        }

        public Version version() {
            return version;
        }

        public Letter newestLetter() {
            return sheet.read().letter();
        }

        public List<String> onTheWay() {
            return List.copyOf(onTheWay);
        }

        public Instant began() {
            return began;
        }

        public Optional<Ended> end() {
            return Optional.ofNullable(end);
        }
    }

    public record Ended(Plan plan, Instant at) { }

    private final Map<String, OnePlan> plans = new ConcurrentHashMap<>();
    private final Rules rules;
    private final Versions versions;
    private final Runs runs;

    public Plans(Rules rules, Versions versions, Runs runs) {
        this.rules = rules;
        this.versions = versions;
        this.runs = runs;
    }

    /** @throws TooManyException when four are being made; nothing is started then */
    public synchronized OnePlan start(Version version, String letter, Party party) {
        if (plans.values().stream().filter(plan -> plan.end == null).count() >= AT_ONCE) {
            throw new TooManyException();
        }
        OnePlan plan = new OnePlan(version, new Sheet(rules, letter, party), runs.start());
        Planner planner = versions.of(version, plan.run, plan.onTheWay::add);
        plans.put(plan.id, plan);
        try {
            Thread.startVirtualThread(() -> plan.end = new Ended(run(planner, plan.sheet), Instant.now()));
        } catch (Throwable notStarted) { // nobody would ever end it
            plans.remove(plan.id);
            throw notStarted;
        }
        return plan;
    }

    /** A mistake of ours ends the plan as well, with a reason: nobody waits for a thread that has died. */
    public static Plan run(Planner version, Sheet sheet) {
        try {
            return version.plan(sheet);
        } catch (Throwable mistake) {
            Calls.logOurs(mistake);
            return Plan.of(sheet.end(), part ->
                    new Missing(true, "the plan stopped: a mistake in the program", null));
        }
    }

    public Optional<OnePlan> find(String id) {
        return Optional.ofNullable(plans.get(id));
    }

    /** See {@link Sheet#customerWrites}. */
    public void customerWrites(OnePlan plan, String text, UnaryOperator<Party> changes) {
        plan.sheet.customerWrites(text, changes);
    }
}
