package com.agenticsystemdesign.resourceawareoptimization.check;

import com.agenticsystemdesign.resourceawareoptimization.orders.OrderLine;
import java.util.List;

/** What {@link ControlTotals} says about one reading. */
public sealed interface Verdict {

    List<OrderLine> lines();

    /** Lines that add up to the form. A class and not a record, so that only this package can make one. */
    final class Passed implements Verdict {

        private final List<OrderLine> lines;

        Passed(List<OrderLine> lines) {
            this.lines = List.copyOf(lines);
        }

        @Override
        public List<OrderLine> lines() {
            return lines;
        }
    }

    /** Lines that don't: at best a draft for the person who takes over. */
    record Failed(List<OrderLine> lines, String why) implements Verdict {

        public Failed {
            lines = List.copyOf(lines);
        }
    }
}
