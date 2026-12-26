package com.agenticsystemdesign.quarantinedreader.plan;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import com.agenticsystemdesign.quarantinedreader.shop.Field;
import com.agenticsystemdesign.quarantinedreader.shop.Order;

/** One thing that the planner made of Orla's request. Only this package makes one: a letter's value never gets in. */
public abstract sealed class Step {

    public final Field field;

    private Step(Field field) {
        this.field = field;
    }

    /** The planner wrote the value itself. It may have misread her, so this always waits for her click. */
    public static final class Told extends Step {
        public final Change change;

        Told(Change change) {
            super(change.field());
            this.change = change;
        }
    }

    /** Orla leaves the value to the letter: the day of this order, or its number of wheels. */
    public static final class Ask extends Step {
        public final Order order;
        /** The planner didn't quite say that she leaves it to the letter, so the answer never passes by itself. */
        public final boolean onlyByClick;

        Ask(Order order, Field.Of about, boolean onlyByClick) {
            super(new Field(order.id(), about));
            this.order = order;
            this.onlyByClick = onlyByClick;
        }
    }
}
