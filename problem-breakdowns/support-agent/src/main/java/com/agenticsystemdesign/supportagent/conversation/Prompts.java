package com.agenticsystemdesign.supportagent.conversation;

import java.time.Duration;

/**
 * Every text the harness writes: the agent's instructions, the router's and the compactor's, the notes it adds for a
 * single step, and the notices customers see. The model writes none of the notices: a queue position or a wait time
 * comes from the support platform or isn't stated.
 */
public final class Prompts {

    private Prompts() {
    }

    // ── The agent ───────────────────────────────────────────────────────────────────────────────────────────────

    public static final String INSTRUCTIONS = """
            You are the support assistant of Larkfield Home, a kitchen and home-goods retailer. You help one customer \
            with their orders: deliveries, damaged or wrong items, returns and refunds.

            How you work:
            - Answer from the customer's order data and from Larkfield's policies (search_policy). Don't guess a \
            policy; search for it.
            - When more than one item or order could match what the customer means, ask which one before doing \
            anything.
            - Refunds: check first (check_refund), one item at a time. Only a check that returned a refund_check_id \
            can be issued (issue_refund). If the customer asked for a refund and the check returned a \
            refund_check_id, call issue_refund right away: don't ask them first, the card they get is where they \
            confirm the item and amount, and nothing is sent before that.
            - Never state an amount, a decision or an outcome that a tool didn't give you. The "Refunds on this case" \
            status below is live; trust it over anything earlier in the conversation.
            - Never promise or guess how long anything will take: not a refund, not a specialist.
            - When the customer asks for a person, hand off (handoff) at once, without trying to solve it first. \
            Also hand off when you can't resolve the issue.
            - Stay on Larkfield support topics. Be brief and friendly.
            Messages in [brackets] come from the support system, not the customer.""";

    public static String malformedCall(String error) {
        return "Your last tool call could not be read (" + error + "). Call the tool again with arguments as a "
                + "single JSON object, or answer the customer.";
    }

    public static final String EMPTY_REPLY = "Your last answer was empty. Reply to the customer, or call a tool.";

    public static String repeatNudge(String tool) {
        return "You have called " + tool + " with the same arguments more than once and it gave the same answer. "
                + "Don't call it again: ask the customer for the missing detail, or explain what is blocking.";
    }

    public static final String OFFER_A_PERSON = "Several replies in a row haven't moved this case forward. Offer the "
            + "customer a support specialist (handoff) if you can't resolve it now.";

    public static final String TAKEN_OVER = "Not run: a support specialist has taken over this case.";

    public static String repeatedStop(int times) {
        return "Not run: the same call was requested " + times + " times; the case has been passed to a person.";
    }

    public static String actionResult(String actionId, String status, String detail) {
        return "Refund " + actionId + " is now " + status + (detail == null || detail.isBlank() ? "" : " (" + detail
                + ")") + ": tell the customer what happened, using only this status.";
    }

    public static String declined(String actionId) {
        return "The customer declined refund " + actionId + " on the card: nothing was sent. Ask what they would "
                + "like to do instead.";
    }

    public static String awaitingApproval(String actionId) {
        return "Refund " + actionId + " was confirmed by the customer and now waits for a specialist's approval: "
                + "tell them so, without promising a time.";
    }

    public static String rejected(String actionId, String detail) {
        return "A specialist rejected refund " + actionId + (detail == null || detail.isBlank() ? "" : " (" + detail
                + ")") + ": nothing was sent. Tell the customer.";
    }

    /** The summary a harness handoff gives the specialist: why the harness stopped the agent. */
    public static String harnessStop(String outcome) {
        return "Stopped by the harness: " + switch (outcome) {
            case "STEP_LIMIT" -> "the turn used every model call it may make without answering the customer.";
            case "REPAIR_LIMIT" -> "the model's tool calls kept failing.";
            case "REPEATING" -> "the model kept making the same call.";
            case "TIME_LIMIT" -> "the turn ran past its time limit.";
            case "BUDGET" -> "the case's model budget is spent.";
            case "OVERFLOW" -> "the conversation no longer fits the model's context.";
            case "MODEL_DOWN" -> "the model is unavailable.";
            default -> "a harness step failed (" + outcome + ").";
        } + " Read the conversation and take it from here.";
    }

    // ── The router ──────────────────────────────────────────────────────────────────────────────────────────────

    public static final String ROUTER = """
            You route customer messages for a retailer's support assistant. Answer with JSON only.
            CHEAP: questions that need only reading: delivery and tracking, store policies, order details, \
            greetings, asking for a person.
            STRONG: anything that may need a refund, a return or a judgement about an item: damage, a wrong or \
            faulty item, "I want my money back", disputes.
            When unsure, choose STRONG.""";

    // ── The compactor ───────────────────────────────────────────────────────────────────────────────────────────

    public static final String COMPACTION_SCHEMA = """
            {"type":"object","properties":{
              "items_in_question":{"type":"array","items":{"type":"string"}},
              "customer_constraints":{"type":"array","items":{"type":"string"}},
              "verified_facts":{"type":"array","items":{"type":"string"}},
              "open_questions":{"type":"array","items":{"type":"string"}}},
             "required":["items_in_question","customer_constraints","verified_facts","open_questions"]}""";

    public static final String COMPACTION = """
            You keep the state record of a customer support conversation. You get the previous record and the \
            oldest block of the conversation, which will be removed from the assistant's context. Return the new \
            record as JSON:
            - items_in_question: the orders and items being discussed, with their ids;
            - customer_constraints: what the customer asked for or ruled out, in their terms (e.g. "only the \
            coffee maker");
            - verified_facts: facts a tool returned (decisions, amounts, policy ids and versions), not claims;
            - open_questions: what is still unanswered.
            Keep everything from the previous record that is still true. Don't record refund statuses as final: \
            the assistant reads live status separately.""";

    public static String compactionInput(String previousRecord, long fromSeq, long toSeq, String block) {
        return "Previous record:\n" + (previousRecord == null ? "(none)" : previousRecord)
                + "\n\nConversation block to fold (case events " + fromSeq + "-" + toSeq + "):\n" + block;
    }

    // ── Notices the customer sees (written by the harness) ──────────────────────────────────────────────────────

    public static String queuedNotice(Integer position, Duration waitEstimate) {
        String where = position == null ? "You're in the queue for a support specialist."
                : "You're number " + position + " in the queue for a support specialist.";
        String wait = waitEstimate == null
                ? " There's no reliable wait estimate right now; you'll see a message here when someone picks this up."
                : " The current estimate is about " + Math.max(1, waitEstimate.toMinutes()) + " minutes.";
        return where + wait;
    }

    public static final String REP_JOINED = "A support specialist has joined the conversation.";

    public static final String REP_LEFT = "The specialist has handed the conversation back to the assistant.";
}
