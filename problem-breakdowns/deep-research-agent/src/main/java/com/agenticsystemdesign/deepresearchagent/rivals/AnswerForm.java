package com.agenticsystemdesign.deepresearchagent.rivals;

import static com.agenticsystemdesign.deepresearchagent.gateway.Form.number;
import static com.agenticsystemdesign.deepresearchagent.gateway.Form.oneOf;
import static com.agenticsystemdesign.deepresearchagent.gateway.Form.text;

import com.agenticsystemdesign.deepresearchagent.gateway.Form;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse;
import com.agenticsystemdesign.deepresearchagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.deepresearchagent.gateway.UnreadableReplyException;
import com.agenticsystemdesign.deepresearchagent.question.Kind;
import com.agenticsystemdesign.deepresearchagent.search.OneLine;
import java.util.ArrayList;
import java.util.List;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.ObjectNode;

/** The form that every rival fills in at the end, and what it comes to. */
final class AnswerForm {

    static final String NO_USABLE_REPLY = "NO_USABLE_REPLY";
    static final String STOPPED = "STOPPED";

    /**
     * @param says    as in {@link Answer}
     * @param sources how many independent sources the model counts
     */
    record Filled(String says, int sources, String why) {

        /** As it stands on the screen: "72 percent. Independent sources: 3", and under it why. */
        List<String> lines() {
            List<String> lines = new ArrayList<>(List.of(switch (says) {
                case NO_USABLE_REPLY -> "No usable reply.";
                case STOPPED -> "Stopped by a limit of ours: " + why;
                default -> inWords(says) + ". Independent sources: " + sources;
            }));
            if (!why.isBlank() && !says.equals(STOPPED)) {
                lines.addAll(Screen.fold("\"" + OneLine.of(why) + "\"", ""));
            }
            return lines;
        }

        static String inWords(String says) {
            return says.matches("\\d+") ? says + " percent" : says.replace('_', ' ');
        }
    }

    private AnswerForm() { }

    static String asked(Kind kind, String rules) {
        return "Answer in the form.\nanswer: " + (kind == Kind.PERCENT
                ? "the number of percent, or -1 if the pages don't show it, or -2 if independent sources"
                        + " contradict each other"
                : "YES, NO, THEY_DISAGREE if independent sources contradict each other, or NOT_KNOWN if"
                        + " the pages don't show it")
                + "\nindependent_sources: how many independent sources found this out."
                + (rules.isEmpty() ? "" : "\n" + rules) + "\nwhy: one or two sentences.";
    }

    static ObjectNode of(Kind kind) {
        return Form.object("why", text(), "answer", answer(kind), "independent_sources", number());
    }

    /** The same, with something to fill in first. */
    static ObjectNode of(Kind kind, String first, ObjectNode field) {
        return Form.object(first, field, "why", text(), "answer", answer(kind),
                "independent_sources", number());
    }

    private static ObjectNode answer(Kind kind) {
        return kind == Kind.PERCENT ? number() : oneOf("YES", "NO", "THEY_DISAGREE", "NOT_KNOWN");
    }

    static Filled read(ModelResponse reply, Kind kind) {
        try {
            JsonNode form = Form.filledIn(reply);
            int sources = Form.number(form, "independent_sources");
            return sources < 0 ? unusable(reply)
                    : new Filled(says(form, kind), sources, Form.text(form, "why"));
        } catch (UnreadableReplyException e) {
            return unusable(reply);
        }
    }

    /** A reply that our limit cut off is no answer, and no mistake of the model's either. */
    static Filled unusable(ModelResponse reply) {
        return reply.finishReason() == FinishReason.LENGTH ? new Filled(STOPPED, 0, "its reply was cut off")
                : new Filled(NO_USABLE_REPLY, 0, "");
    }

    private static String says(JsonNode form, Kind kind) {
        if (kind == Kind.YES_NO) {
            return Form.oneOf(YesNo.class, form, "answer").name();
        }
        int number = Form.number(form, "answer");
        if (number < -2 || number > 100) {
            throw new UnreadableReplyException();
        }
        return number == -1 ? "NOT_KNOWN" : number == -2 ? "THEY_DISAGREE" : "" + number;
    }

    private enum YesNo { YES, NO, THEY_DISAGREE, NOT_KNOWN }
}
