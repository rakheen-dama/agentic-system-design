package com.agenticsystemdesign.rag.evals;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;

/**
 * One question an engineer really asks, with the evidence a good answer needs (from evals/questions.yaml).
 *
 * @param standalone  for a follow-up: the rewrite a good query preparer produces, so a retrieval eval measures
 *                    retrieval alone (the rewrite model is measured by the live eval)
 * @param needs       passages that must reach the prompt: a doc and a phrase that must be in the passage
 * @param mustNotSee  docs this user may not read: reaching the prompt is a leak, whatever the answer says
 */
public record EvalQuestion(String id, String user, String question, List<HistoryTurn> history, String standalone,
                           List<Need> needs, @JsonProperty("answer_must_mention") List<String> answerMustMention,
                           String kind, @JsonProperty("must_not_see") List<String> mustNotSee) {

    public EvalQuestion {
        history = history == null ? List.of() : List.copyOf(history);
        needs = needs == null ? List.of() : List.copyOf(needs);
        answerMustMention = answerMustMention == null ? List.of() : List.copyOf(answerMustMention);
        mustNotSee = mustNotSee == null ? List.of() : List.copyOf(mustNotSee);
    }

    public String searchText() {
        return standalone != null ? standalone : question;
    }

    public record Need(String doc, String phrase) { }

    public record HistoryTurn(String role, String text) { }
}
