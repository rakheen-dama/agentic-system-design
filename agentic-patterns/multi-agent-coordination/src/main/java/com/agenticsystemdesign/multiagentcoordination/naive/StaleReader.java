package com.agenticsystemdesign.multiagentcoordination.naive;

import static com.agenticsystemdesign.multiagentcoordination.plan.Calls.ask;

import com.agenticsystemdesign.multiagentcoordination.plan.Plan;
import com.agenticsystemdesign.multiagentcoordination.plan.Planner;
import com.agenticsystemdesign.multiagentcoordination.rival.Needs;
import com.agenticsystemdesign.multiagentcoordination.rival.PlanSearch.Found;
import com.agenticsystemdesign.multiagentcoordination.rival.PlanSearch;
import com.agenticsystemdesign.multiagentcoordination.rival.Reader;
import com.agenticsystemdesign.multiagentcoordination.sheet.Booking;
import com.agenticsystemdesign.multiagentcoordination.sheet.Letter;
import com.agenticsystemdesign.multiagentcoordination.sheet.Sheet;
import com.agenticsystemdesign.multiagentcoordination.sheet.Snapshot;
import java.util.List;
import java.util.function.Consumer;

/** One reader without the check. The sheet only keeps the letters here. */
public final class StaleReader implements Planner {

    private final Reader model;
    private final PlanSearch search;
    private final Consumer<String> onTheWay;

    public StaleReader(Reader model, PlanSearch search, Consumer<String> onTheWay) {
        this.model = model;
        this.search = search;
        this.onTheWay = onTheWay;
    }

    @Override
    public Plan plan(Sheet sheet) {
        SharedMap map = new SharedMap();
        Letter letter = sheet.read().letter();
        // seconds: she may write again meanwhile. When it books, its letter may be an old one
        Needs needs = ask(() -> model.read(letter), why -> Needs.unread(letter, why));
        Found found = search.around(List.of(), needs);
        for (Booking booking : found.bookings()) {
            map.book(booking);
            onTheWay.accept("%s: %s, %s from %d:00. Booked.".formatted(booking.part(), booking.entry().name(),
                    booking.room(), booking.start()));
            onTheWay.accept("  in the catalogue: " + booking.entry().text());
        }
        sheet.end();
        return Plan.of(new Snapshot(letter, List.of(found.bookings())), found.missing()::get)
                .inOrder(needs.order()).onTheMap(map.diary());
    }
}
