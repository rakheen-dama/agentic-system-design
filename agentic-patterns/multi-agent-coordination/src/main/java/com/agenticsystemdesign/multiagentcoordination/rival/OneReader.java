package com.agenticsystemdesign.multiagentcoordination.rival;

import static com.agenticsystemdesign.multiagentcoordination.plan.Calls.ask;

import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Planner;
import com.agenticsystemdesign.multiagentcoordination.rival.PlanSearch.Found;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import java.util.List;
import java.util.function.Consumer;

/** The rival: one model that only reads the letter. Code does the choosing, and hands all in at once. */
public final class OneReader implements Planner {

    private final Reader model;
    private final PlanSearch search;
    private final Consumer<String> onTheWay;

    public OneReader(Reader model, PlanSearch search, Consumer<String> onTheWay) {
        this.model = model;
        this.search = search;
        this.onTheWay = onTheWay;
    }

    @Override
    public Plan plan(Sheet sheet) {
        while (true) {
            Letter letter = sheet.read().letter();
            // seconds: she may write again meanwhile
            Needs needs = ask(() -> model.read(letter), why -> Needs.unread(letter, why));
            // around whatever others have booked by now
            Found found = search.around(sheet.read().bookings(), needs);
            List<String> no = sheet.write(found.bookings());
            if (no.isEmpty() && sheet.close(letter)) {
                return Plan.of(sheet.read(), found.missing()::get).inOrder(needs.order());
            }
            onTheWay.accept(no.isEmpty() ? "she has written again" : "refused: " + String.join("; ", no));
        }
    }
}
