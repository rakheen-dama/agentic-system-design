package com.agenticsystemdesign.goalmonitoring.agent;

import com.agenticsystemdesign.goalmonitoring.festival.Festival;
import com.agenticsystemdesign.goalmonitoring.festival.Rota;
import com.agenticsystemdesign.goalmonitoring.gateway.Message;
import com.agenticsystemdesign.goalmonitoring.goal.GoalContract;
import com.agenticsystemdesign.goalmonitoring.goal.Measurement;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Everything the agent reads, apart from its tools' results. This is the only class on the agent's side that knows the
 * contract and the measurements, and it only turns them into text. The wordings were tried on qwen3.5:4b (see the
 * README); a changed word needs a new try.
 */
public final class Prompts {

    static final String UNREADABLE_CALL = "Your last tool call could not be read. Call the tool again.";
    static final String NO_TOOL =
            "No tool was called. Call assign or clear, or finish if the rota is right.";

    private Prompts() { }

    /** The goal in words, then the rota with everything a move depends on, so that nothing has to be derived. */
    public static List<Message> opening(GoalContract contract, Rota rota) {
        return List.of(Message.system(system(contract)), Message.user(view(contract, rota) + "\n\nFill the rota."));
    }

    private static String system(GoalContract contract) {
        String promises = contract.promisedShifts().stream()
                .map(shift -> "%s (%s)".formatted(shift, contract.promises().get(shift)))
                .collect(Collectors.joining(", "));
        return """
                You fill the volunteer rota for the Brackenford Book Festival. Use the tools to change the rota.
                The rota is right when all of this is true:
                - every shift has one of the volunteers who can do it;
                - nobody is on two shifts at the same time (the same day and half-day);
                - nobody has more than %d shifts.%s
                Work by calling tools, several at once if you like. assign replaces whoever is on the shift, so \
                there is no need to clear it first. Don't write explanations. Check the whole rota against these \
                rules before you call finish.""".formatted(contract.maxShifts(), promises.isEmpty() ? ""
                : "\nThese shifts are promised to the volunteer and must not change: " + promises + ".");
    }

    private static String view(GoalContract contract, Rota rota) {
        Festival festival = contract.festival();
        Stream<String> shifts = festival.shifts().stream().map(shift -> "- %s: can be done by %s. Now: %s."
                .formatted(shift.id(), String.join(", ", festival.whoCanDo(shift)), nameOn(rota, shift.id())));
        Stream<String> volunteers = festival.volunteerNames().stream().map(name -> {
            List<String> theirs = rota.shiftsOf(name);
            return "- %s: %s. %s".formatted(name, theirs.isEmpty() ? "no shifts" : String.join(", ", theirs),
                    room(contract.maxShifts() - theirs.size()));
        });
        return Stream.of(Stream.of("Shifts, who can do them, and who is on them now:"), shifts,
                        Stream.of("", "Volunteers now:"), volunteers)
                .flatMap(lines -> lines).collect(Collectors.joining("\n"));
    }

    private static String room(int left) {
        return left > 0 ? "Has room for " + left + " more." : left == 0 ? "Full." : "Has " + -left + " too many.";
    }

    /** The answer to {@code finish} when the probe disagrees. */
    public static String refusedClaim(GoalContract contract, Measurement measured) {
        return "Not finished. A check of the rota found:\n" + found(contract, measured)
                + "\nEverything else is right: leave it alone.";
    }

    /** For an agent that gets nowhere and hasn't asked: the same measurement, and no advice on how to work. */
    public static String toldGaps(GoalContract contract, Measurement measured) {
        return (contract.stallAfter() == 3 ? "Three" : contract.stallAfter())
                + " turns have brought no improvement. A check of the rota found:\n" + found(contract, measured)
                + "\nEverything else is right.";
    }

    public static String undone(GoalContract contract, List<String> brokenPromises) {
        return "That turn changed a promised shift (" + brokenPromises.stream()
                .map(shift -> shift + " is promised to " + contract.promises().get(shift))
                .collect(Collectors.joining(", ")) + "), so all its changes were undone.";
    }

    private static String found(GoalContract contract, Measurement measured) {
        Stream<String> broken = measured.brokenPromises().stream().map(shift -> "%s is promised to %s, but has %s."
                .formatted(shift, contract.promises().get(shift), nameOn(measured.rota(), shift)));
        return Stream.concat(measured.gapTexts().stream(), broken).map(line -> "- " + line)
                .collect(Collectors.joining("\n"));
    }

    private static String nameOn(Rota rota, String shift) {
        return rota.on(shift) == null ? "nobody" : rota.on(shift);
    }
}
