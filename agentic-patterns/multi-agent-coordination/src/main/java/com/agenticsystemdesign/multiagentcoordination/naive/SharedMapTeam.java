package com.agenticsystemdesign.multiagentcoordination.naive;

import com.agenticsystemdesign.multiagentcoordination.mill.Part;
import com.agenticsystemdesign.multiagentcoordination.plan.Missing;
import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Planner;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import com.agenticsystemdesign.multiagentcoordination.team.Agent;
import com.agenticsystemdesign.multiagentcoordination.team.Answer;
import com.agenticsystemdesign.multiagentcoordination.team.SideBySide;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * The team without the fix: the same three agents, side by side. Each writes what it chose into one map and
 * says "booked". The sheet only keeps the letters here.
 */
public final class SharedMapTeam implements Planner {

    private final Agent agent;
    private final Consumer<String> onTheWay;

    public SharedMapTeam(Agent agent, Consumer<String> onTheWay) {
        this.agent = agent;
        this.onTheWay = onTheWay;
    }

    @Override
    public Plan plan(Sheet sheet) {
        SharedMap map = new SharedMap();
        Letter letter = sheet.read().letter();
        List<Booking> booked = new ArrayList<>();
        Map<Part, Answer> answers = SideBySide.ask(agent, new Snapshot(letter, List.of()));
        answers.forEach((part, answer) -> {
            if (answer.booking() != null) {
                map.book(answer.booking());
                booked.add(answer.booking());
                onTheWay.accept("%s: %s, %s from %d:00. Booked.".formatted(part,
                        answer.booking().entry().name(), answer.booking().room(), answer.booking().start()));
            }
        });
        sheet.end();
        return Plan.of(new Snapshot(letter, booked), part -> new Missing(answers.get(part).wanted(),
                answers.get(part).reason(), answers.get(part).understood())).onTheMap(map.diary());
    }
}
