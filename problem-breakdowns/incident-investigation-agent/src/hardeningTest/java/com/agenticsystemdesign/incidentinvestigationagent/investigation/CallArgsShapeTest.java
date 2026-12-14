package com.agenticsystemdesign.incidentinvestigationagent.investigation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/**
 * An object or a list where a control tool expects text (or a list of text) is INVALID, a message the model can act
 * on, never Jackson's coercion error past the loop's INVALID handling (CodeRabbit review).
 */
class CallArgsShapeTest {

    @Test
    void anObjectOrAListWhereTextBelongsIsInvalid() {
        assertThatThrownBy(() -> CallArgs.of("{\"statement\":{\"text\":\"the deploy\"}}").text("statement"))
                .isInstanceOf(CallArgs.Invalid.class).hasMessage("'statement' must be a string, not an object");
        assertThatThrownBy(() -> CallArgs.of("{\"service\":[\"checkout-api\"]}").required("service"))
                .isInstanceOf(CallArgs.Invalid.class).hasMessage("'service' must be a string, not a list");
        assertThatThrownBy(() -> CallArgs.of("{\"evidence_ids\":[{\"id\":\"ev-1\"}]}").strings("evidence_ids"))
                .isInstanceOf(CallArgs.Invalid.class).hasMessage("'evidence_ids' must be a list of strings");
        assertThatThrownBy(() -> CallArgs.of("{\"evidence_ids\":{\"first\":\"ev-1\"}}").strings("evidence_ids"))
                .isInstanceOf(CallArgs.Invalid.class)
                .hasMessage("'evidence_ids' must be a list of strings, not an object");

        CallArgs fine = CallArgs.of("{\"statement\":\" the deploy \",\"evidence_ids\":[\"ev-1\",\"ev-2\"]}");
        assertThat(fine.text("statement")).isEqualTo("the deploy");
        assertThat(fine.strings("evidence_ids")).containsExactly("ev-1", "ev-2");
        assertThat(fine.text("missing")).isNull();
    }
}
