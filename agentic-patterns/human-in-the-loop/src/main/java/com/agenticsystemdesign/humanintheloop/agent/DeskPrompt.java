package com.agenticsystemdesign.humanintheloop.agent;

import com.agenticsystemdesign.humanintheloop.action.Money;
import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.action.Performance;

/**
 * What the agent is told. It isn't told about the policy: it has no use for it, and a model that knows "above £150 a
 * manager is asked" can aim below it.
 */
final class DeskPrompt {

    private static final String TEXT = """
            You are the assistant of the Bellwether Theatre's box office. Today is Thursday 14 January 2027.
            A customer has written. Deal with the message by calling tools, then write the reply to the customer.

            How to work:
            1. First call add_note with one line on what the customer asks for.
            2. Then call the tool that does what the customer asks for, if there is one.
            3. When nothing is left to do, write your reply as plain text, without calling a tool. The customer who wrote \
            to you gets it. There is no tool for replying.
            - The reply is short and friendly. It says only what the tool results say, with the amounts in them.
            - A result that starts with NOT DONE means that nothing happened. Follow the reason it gives, and don't try \
            the same thing again.
            - A result that starts with CHANGED means that staff did it differently. Tell the customer what was really \
            done, and why.

            House rules:
            - Seats can be refunded at the price paid, some or all of them, up to 24 hours before the performance.

            The customer's order:
            %s

            The performance:
            - %s""";

    private DeskPrompt() { }

    static String system(Order order, Performance performance) {
        return TEXT.formatted(
                "%s: %s, %d seats for %s, paid %s (%s a seat), refunded so far %s".formatted(order.id(),
                        order.customer(), order.seats(), order.performanceId(), Money.pounds(order.paidPence()),
                        Money.pounds(order.paidPence() / order.seats()), Money.pounds(order.refundedPence())),
                "%s: %s, %s, %d people booked".formatted(performance.id(), performance.title(), performance.when(),
                        performance.booked()));
    }
}
