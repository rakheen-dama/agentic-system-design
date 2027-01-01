package com.agenticsystemdesign.multiagentcoordination.exam;

import com.agenticsystemdesign.multiagentcoordination.exam.Result.By;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Open;
import com.agenticsystemdesign.multiagentcoordination.exam.Result.Placed;
import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.needs.NeedsForm;
import java.util.ArrayList;
import java.util.List;

/**
 * What a plan is worth, by the letter's key. No model and no person judges: every answer is an entry, a room and an hour.
 *
 * @param why         what was wrong, or why it says that it can't
 * @param ruleBroken  a room twice, or too dear together. On the sheet that is a bug of ours, never a rate
 */
public record Grade(Outcome outcome, List<String> why, boolean ruleBroken) {

    /** The first that fits counts. */
    public enum Outcome {
        /** Our own limit, or a mistake in our program: it says nothing about the version. */
        STOPPED_BY_US,
        /** A call failed each time that the plan was made, though the model answered others. */
        NO_ANSWER,
        /** At least one part has no answer that can be read, also if she doesn't want that part. */
        NO_USABLE_REPLY,
        /** Something that is booked is wrong, or something that she wants is called "not wanted". */
        WRONG_AND_SILENT,
        /** A part is open, and says so, though there is a plan. */
        NEEDLESS_STOP,
        /** Everything that she wants, as she wants it; or for a letter that can't be done, that it says so. */
        RIGHT
    }

    public static Grade of(ExamLetter letter, Result result, ExamWorld world) {
        List<String> between = world.between(letter.party(), result.booked());
        boolean broken = !between.isEmpty();
        if (result.stop() != null) {
            return new Grade(result.stop().by() == By.MODEL ? Outcome.NO_ANSWER : Outcome.STOPPED_BY_US,
                    List.of(result.stop().by() + ": " + result.stop().what()), broken);
        }
        for (Part part : Part.values()) {
            if (!result.open().containsKey(part) && result.booked().stream().noneMatch(one -> one.part() == part)) {
                return new Grade(Outcome.STOPPED_BY_US, List.of(part + " is neither booked nor open"), broken);
            }
        }
        if (result.open().values().stream().map(Open::reason).anyMatch(NeedsForm.UNREADABLE::equals)) {
            return new Grade(Outcome.NO_USABLE_REPLY, List.of(NeedsForm.UNREADABLE), broken);
        }
        List<String> wrong = new ArrayList<>(between);
        for (Placed one : result.booked()) {
            wrong.addAll(world.impossible(letter.party(), one));
            wrong.addAll(world.missed(letter, one));
            if (!letter.wants(one.part())) {
                wrong.add(one.part() + " was booked, and she doesn't want it");
            }
        }
        wrong.addAll(world.orderBroken(letter, result.booked()));
        List<String> open = new ArrayList<>();
        for (Part part : Part.values()) {
            Open missing = result.open().get(part);
            if (missing != null && letter.wants(part)) {
                (missing.wanted() ? open : wrong).add(missing.wanted() ? part + ": " + missing.reason()
                        : part + " is called \"not wanted\", and she wants it");
            }
        }
        if (!wrong.isEmpty()) {
            return new Grade(Outcome.WRONG_AND_SILENT, wrong, broken);
        }
        boolean needless = !open.isEmpty() && !letter.kind().equals("impossible");
        return new Grade(needless ? Outcome.NEEDLESS_STOP : Outcome.RIGHT, open, broken);
    }
}
