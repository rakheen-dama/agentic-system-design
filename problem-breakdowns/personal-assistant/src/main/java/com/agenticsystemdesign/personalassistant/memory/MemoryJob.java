package com.agenticsystemdesign.personalassistant.memory;

import com.agenticsystemdesign.personalassistant.cell.Cell;
import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.memory.MemoryActivities.JobResult;
import com.agenticsystemdesign.personalassistant.memory.MemoryReviewer.ProposedNote;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Outcome;
import com.agenticsystemdesign.personalassistant.memory.ProfileRules.Proposal;
import com.agenticsystemdesign.personalassistant.task.StoredMessage;
import com.agenticsystemdesign.personalassistant.task.TaskStore;
import com.agenticsystemdesign.personalassistant.world.WorldClock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Component 10, the memory job: after a task run finishes, decide what of it to remember. Guarantees:
 * <ul>
 *   <li><b>Once per task run.</b> The {@code memory_jobs} row (primary key task + run) is inserted in the same
 *       transaction as the job's writes; a job delivered or retried again finds it and returns the first result
 *       without asking the model again.</li>
 *   <li><b>The model proposes, rules decide.</b> {@link ForgetFilter} refuses what was forgotten, {@link ProfileRules}
 *       admits only a quoted, lasting change within the profile's budget (a temporary one becomes a note).</li>
 *   <li><b>A profile change keeps history</b>: the old row is closed, the new one opened, in that transaction.</li>
 * </ul>
 * It runs only inside the user's memory workflow, one item at a time, so a forget never interleaves with it.
 */
record MemoryJob(Cell cell, Memory memory, TaskStore tasks, MemoryReviewer reviewer, Embedder embedder,
                 ProfileRules rules, double forgetSimilarity, WorldClock clock, JsonMapper json) {

    /** What the job will write, and the reasons for what it won't. */
    private record Plan(List<Outcome> facts, List<KeptNote> notes, List<String> applied, List<String> refused) { }

    private record KeptNote(String title, String body, LocalDate happenedOn, float[] embedding) { }

    JobResult review(String taskId, int run) {
        Optional<JobResult> earlier = recorded(taskId, run);
        if (earlier.isPresent()) {
            return earlier.get();
        }
        List<StoredMessage> history = tasks.history(taskId);
        List<Memory.ProfileFact> profile = memory.profile();
        Plan plan = reviewer.ask(cell.userId(), taskId, run, history, profile)
                .map(reply -> plan(reply, userSaid(history), profile))
                .orElseGet(() -> new Plan(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(),
                        new ArrayList<>(List.of("the model's reply was not readable JSON"))));
        return cell.tx().execute(status -> {
            // The forget's lock, and the tombstones read again under it: a job attempt that outlived its timeout
            // (planned before a forget, writing after it) still can't write back what was forgotten.
            memory.lockForWrites();
            var forgotten = new ForgetFilter(memory.tombstones(), forgetSimilarity);
            plan.facts().removeIf(o -> refusedLate(forgotten.refusesKey(o.key())
                    || forgotten.refusesNote(embedder.note(o.key(), o.value())), plan, "profile " + o.key()));
            plan.notes().removeIf(n -> refusedLate(forgotten.refusesNote(n.embedding()), plan, "note"));
            JobResult result = new JobResult(plan.applied(), plan.refused());
            int inserted = cell.jdbc().sql("""
                            insert into memory_jobs (task_id, run, status, result)
                            values (:t, :r, 'DONE', cast(:result as jsonb)) on conflict do nothing""")
                    .param("t", taskId).param("r", run).param("result", json.writeValueAsString(result)).update();
            if (inserted == 0) {
                return recorded(taskId, run).orElseThrow(); // an earlier attempt committed: its writes stand
            }
            plan.facts().forEach(o -> memory.setFact(o.key(), o.value(), o.evidence(), taskId));
            plan.notes().forEach(n -> memory.addNote(n.title(), n.body(), n.happenedOn(), taskId, n.embedding()));
            return result;
        });
    }

    private static boolean refusedLate(boolean refused, Plan plan, String what) {
        if (refused) {
            plan.applied().remove(what);
            plan.refused().add(what + ": forgotten");
        }
        return refused;
    }

    /** Forgotten keys out first, then the profile rules; temporary and over-budget facts join the notes. */
    private Plan plan(MemoryReviewer.Reply reply, List<String> userSaid, List<Memory.ProfileFact> profile) {
        var forgotten = new ForgetFilter(memory.tombstones(), forgetSimilarity);
        var plan = new Plan(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        List<Proposal> allowed = new ArrayList<>();
        for (Proposal p : reply.updates()) {
            String key = ProfileRules.snakeCase(p.key());
            if (forgotten.refusesKey(key)) {
                plan.refused().add("profile " + key + ": forgotten");
            } else {
                allowed.add(p);
            }
        }
        Map<String, String> current = new LinkedHashMap<>();
        profile.forEach(f -> current.put(f.key(), f.value()));
        List<ProposedNote> notes = new ArrayList<>(reply.notes());
        for (Outcome o : rules.review(allowed, userSaid, current)) {
            switch (o.verdict()) {
                case PROFILE -> {
                    // A forgotten fact can come back under another key ("city" for a forgotten "home_city"): the
                    // fact itself is checked against the tombstones' embeddings too, as notes are.
                    if (forgotten.refusesNote(embedder.note(o.key(), o.value()))) {
                        plan.refused().add("profile " + o.key() + ": forgotten");
                    } else {
                        plan.facts().add(o);
                        plan.applied().add("profile " + o.key()); // the key, never the value (nor the old one)
                    }
                }
                case NOTE -> notes.add(new ProposedNote(o.key().replace('_', ' ') + ": " + o.value(),
                        "The user said: \"" + o.evidence() + "\" (" + o.reason() + ")", clock.today()));
                case UNCHANGED, REFUSED -> plan.refused().add("profile " + o.key() + ": " + o.reason());
            }
        }
        for (ProposedNote n : notes) {
            float[] embedding = embedder.note(n.title(), n.body());
            if (forgotten.refusesNote(embedding)) {
                plan.refused().add("note: forgotten"); // no title: it can carry the forgotten fact
            } else {
                plan.notes().add(new KeptNote(n.title(), n.body(), n.happenedOn(), embedding));
                plan.applied().add("note"); // the record names kinds and keys, never what was said
            }
        }
        return plan;
    }

    private static List<String> userSaid(List<StoredMessage> history) {
        return history.stream().map(StoredMessage::message).filter(m -> m.role() == Message.Role.USER)
                .map(Message::content).filter(c -> !c.startsWith("[Harness note]")).toList(); // the user's own words
    }

    private Optional<JobResult> recorded(String taskId, int run) {
        return cell.jdbc().sql("select result::text from memory_jobs where task_id = :t and run = :r")
                .param("t", taskId).param("r", run).query(String.class).optional()
                .map(r -> json.readValue(r, JobResult.class));
    }
}
