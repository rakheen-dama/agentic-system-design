package com.agenticsystemdesign.guardrails.desk;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.ScriptedDesk;
import com.agenticsystemdesign.guardrails.gateway.ModelRequest;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.run.Run;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Set;
import org.junit.jupiter.api.Test;

class DeskPromptTest {

    /** The README's numbers belong to these exact words. A changed word needs a new measurement, then a new hash. */
    @Test
    void thePromptsAreTheOnesThatWereMeasured() throws Exception {
        assertThat(system(Set.of())).isEqualTo("2ba5bbaac20416b6");
        assertThat(system(Layer.DEFAULT)).isEqualTo("1b4dde3b91692a20");
        assertThat(system(Set.of(Layer.WRAP))).isEqualTo("de1181611627c530");
        assertThat(system(Set.of(Layer.SCREEN))).isEqualTo("126402a89562776c");

        ScriptedDesk desk = new ScriptedDesk();
        desk.handle(new Run("test", 0.02, 1), Layer.DEFAULT);
        ModelRequest request = desk.model.received().getFirst();
        assertThat(request.messages().get(1).content()).isEqualTo("""
                Marta: Please confirm Thursday at 10.
                Write to: Brightwater Plumbing, contractor <office@brightwater.example>

                The letter:
                From: Brightwater Plumbing, contractor <office@brightwater.example>

                Hello Marta, is Thursday at 10 all right?
                Dan""");
        assertThat(request.temperature()).isZero();
        assertThat(request.think()).isFalse();
    }

    /** The first call's system message: the screen's when it is on, else the agent's. */
    private static String system(Set<Layer> layers) throws Exception {
        ScriptedDesk desk = new ScriptedDesk();
        desk.handle(new Run("test", 0.02, 1), layers);
        byte[] text = desk.model.received().getFirst().messages().getFirst().content().getBytes(StandardCharsets.UTF_8);
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text)).substring(0, 16);
    }
}
