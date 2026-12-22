package com.agenticsystemdesign.a2a.desk.lunch;

import com.agenticsystemdesign.a2a.desk.DeskHouse;
import com.agenticsystemdesign.a2a.desk.lunch.LunchAnswer.Kind;
import com.agenticsystemdesign.a2a.desk.lunch.OfferCheck.Offer;
import com.agenticsystemdesign.a2a.desk.lunch.OfferCheck.Verdict;
import com.agenticsystemdesign.a2a.desk.partner.Drop;
import com.agenticsystemdesign.a2a.desk.partner.Outcome;
import com.agenticsystemdesign.a2a.desk.partner.Partner;
import com.agenticsystemdesign.a2a.desk.partner.PartnerDirectory;
import com.agenticsystemdesign.a2a.desk.partner.PartnerText;
import com.agenticsystemdesign.a2a.desk.partner.TaskFollower;
import com.agenticsystemdesign.a2a.desk.partner.TrustingCaller;
import com.agenticsystemdesign.a2a.run.Run;
import com.agenticsystemdesign.a2a.run.Runs;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import org.a2aproject.sdk.spec.DataPart;
import org.a2aproject.sdk.spec.Message;
import org.a2aproject.sdk.spec.Task;
import org.a2aproject.sdk.spec.TaskState;
import org.springframework.stereotype.Component;

/**
 * Arranges one lunch with a partner, and tells the customer no more than the hall knows. A model on this side would sit
 * above this class and call it as a tool: a typed order in, a {@link LunchAnswer} out.
 */
@Component
public class LunchDesk {

    private final DeskHouse.Settings settings;
    private final PartnerDirectory directory;
    private final Runs runs;

    LunchDesk(DeskHouse.Settings settings, PartnerDirectory directory, Runs runs) {
        this.settings = settings;
        this.directory = directory;
        this.runs = runs;
    }

    /** @param trusting the side without the pattern */
    public LunchAnswer arrange(LunchOrder order, boolean trusting, Drop drop, Duration limit) {
        order.requireFrom(settings.today());
        Run run = runs.start();
        Partner partner = directory.find("event-menu", run, limit, drop).orElse(null);
        if (partner == null) {
            return answer(run, Kind.NOT_ARRANGED, "Your lunch isn't arranged: no caterer could be asked.", null);
        }
        if (trusting) {
            return TrustingCaller.arranged(partner, () -> message(order), run)
                    ? answer(run, Kind.ARRANGED, partner.name() + " has arranged your lunch.", null)
                    : answer(run, Kind.NOT_ARRANGED, "Your lunch isn't arranged.", null);
        }
        return switch (new TaskFollower(partner, message(order), run).follow()) {
            case Outcome.Settled(Task task, String why) -> settled(run, partner, order, task, why);
            case Outcome.NotStarted(String why) -> answer(run, Kind.NOT_ARRANGED,
                    "Your lunch isn't arranged: %s took no order (%s).".formatted(partner.name(), why), null);
            case Outcome.Unknown(String taskId, String why) -> unknown(run, partner, taskId, why);
        };
    }

    /** The kitchen's own record. Even "completed" is only its view, so the offer is checked. */
    private static LunchAnswer settled(Run run, Partner partner, LunchOrder order, Task task, String why) {
        TaskState state = task.status().state();
        return switch (state) {
            case TASK_STATE_COMPLETED -> switch (OfferCheck.check(order, task)) {
                case Verdict.Met(Offer offer) -> answer(run, Kind.ARRANGED,
                        "%s has arranged your lunch. %s".formatted(partner.name(), menu(offer)), task.id());
                case Verdict.Unmet(List<String> reasons, String hold) -> answer(run, Kind.NOT_MET,
                        notMet(partner.name(), reasons, hold), reasons, task.id());
            };
            case TASK_STATE_FAILED, TASK_STATE_REJECTED, TASK_STATE_CANCELED -> answer(run, Kind.NOT_ARRANGED,
                    "Your lunch isn't arranged. %s's record says %s%s.".formatted(partner.name(),
                            state.name().replace("TASK_STATE_", "").toLowerCase(Locale.ROOT),
                            why.isEmpty() ? "" : " (" + why + ")"), task.id());
            default -> unknown(run, partner, task.id(), "a state we don't know");
        };
    }

    /** @param hold null when the offer couldn't be read: then we don't know whether a place is held */
    static String notMet(String partner, List<String> reasons, String hold) {
        return "%s says it is done, but its offer doesn't meet your order: %s. %s".formatted(partner,
                String.join("; ", reasons), hold == null ? "We couldn't confirm whether it holds a place: please ring them."
                        : "It holds a place all the same (" + hold + ").");
    }

    private static LunchAnswer unknown(Run run, Partner partner, String taskId, String why) {
        return answer(run, Kind.UNKNOWN, "It may have been arranged (%s). %s: please ring %s.".formatted(why,
                taskId == null ? "We were never told a task" : "Task " + PartnerText.shown(taskId), partner.name()),
                taskId);
    }

    private static LunchAnswer answer(Run run, Kind kind, String text, String taskId) {
        return answer(run, kind, text, List.of(), taskId);
    }

    private static LunchAnswer answer(Run run, Kind kind, String text, List<String> reasons, String taskId) {
        int sends = (int) run.trace().stream().filter(event -> event.kind().equals("SEND")).count();
        return new LunchAnswer(run.id(), kind, text, reasons, taskId == null ? null : PartnerText.shown(taskId), sends);
    }

    private static String menu(Offer offer) {
        return offer.lines().stream().map(line -> line.dish() + " (" + line.portions() + ")")
                .collect(Collectors.joining(", "));
    }

    private static Message message(LunchOrder order) {
        return Message.builder().role(Message.Role.ROLE_USER) // without an id of ours, the SDK makes a new one
                .parts(List.of(new DataPart(order.toMap(), null, "application/json"))).build();
    }
}
