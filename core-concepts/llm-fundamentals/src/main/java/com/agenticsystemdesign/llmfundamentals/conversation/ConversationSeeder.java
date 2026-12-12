package com.agenticsystemdesign.llmfundamentals.conversation;

import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Conversation;
import com.agenticsystemdesign.llmfundamentals.gateway.Message.Role;
import java.util.List;

/**
 * Fills a conversation with a long, realistic-looking history (a demo knob, not part of the agent), so the
 * long-conversation failure modes can be shown without typing fifty messages. Turn 6 is the assistant
 * mentioning the final-sale damage exception: the detail a later question refers back to.
 */
public final class ConversationSeeder {

    static final String EXCEPTION_TURN = """
            One more thing about your final-sale order: there is an exception to the final-sale rule. An item \
            that arrives damaged or defective can still be refunded if you report the damage within 14 days of \
            delivery. Keep the packaging and take photos if anything looks wrong.""";

    private static final List<String> CUSTOMER = List.of(
            "Hi, I placed an order last week and I'd like to check when it will arrive. The tracking page hasn't "
                    + "changed for a couple of days and I'm a bit worried it got stuck somewhere.",
            "Thanks. Can you also tell me whether I can change the delivery address? I'm going to be staying at my "
                    + "sister's place for a few days and would rather have it delivered there if that's possible.",
            "OK, never mind the address then. Is express shipping available for my next order, and how much does "
                    + "it cost compared with the standard option? I need something by the end of next week.",
            "Good to know. My loyalty points don't seem to show the last purchase. How long does it usually take "
                    + "for points to appear on my account after an order is delivered?",
            "I also wanted to ask about the warranty on the lamp I bought in the spring. It flickers sometimes. "
                    + "Is that something the warranty covers, and what would you need from me to look into it?",
            "Fine, I'll send a short video of the flickering later today. Another question: if the price of an "
                    + "item drops after I buy it, do you refund the difference or not?",
            "Interesting. And the parcel finally moved, the tracking says it's out for delivery today. Will the "
                    + "courier need a signature, or can they leave it with the reception of my building?");

    private static final List<String> ASSISTANT = List.of(
            "I've checked the tracking: the parcel is at the regional depot and the carrier shows a delay of one "
                    + "business day because of volume. It should move again tomorrow, and I'll keep an eye on it.",
            "Unfortunately the address can't be changed once a parcel has left the warehouse, because the carrier "
                    + "controls the delivery from that point. If it doesn't suit you, you can refuse the delivery.",
            "Yes, express shipping costs 14.99 and arrives within two business days when you order before noon. "
                    + "Standard shipping is free over 50 and usually takes three to seven business days.",
            "Points normally appear within 48 hours of delivery. I can see the order is still in transit, so the "
                    + "points for it will be added once the carrier confirms the delivery.",
            "A lamp that flickers is likely covered: home appliances have a two-year warranty against faults. "
                    + "Please send a short video of the problem and I'll arrange a repair or replacement.",
            "If a price drops within seven days of delivery, you can get the difference as store credit. That "
                    + "doesn't apply to final-sale items or to flash sales shorter than twenty-four hours.",
            "The courier can leave it with your building's reception if you've given permission on the tracking "
                    + "page; otherwise they'll ask for a signature. You can change that preference until it arrives.");

    private ConversationSeeder() { }

    /** Adds {@code turns} turns, alternating customer and assistant, with the exception at turn 6. */
    public static void seed(Conversation c, int turns) {
        for (int i = 1; i <= turns; i++) {
            if (i == 6) {
                c.add(Role.ASSISTANT, EXCEPTION_TURN);
            } else if (i % 2 == 1) {
                c.add(Role.USER, CUSTOMER.get((i / 2) % CUSTOMER.size()));
            } else {
                c.add(Role.ASSISTANT, ASSISTANT.get((i / 2 - 1) % ASSISTANT.size()));
            }
        }
    }
}
