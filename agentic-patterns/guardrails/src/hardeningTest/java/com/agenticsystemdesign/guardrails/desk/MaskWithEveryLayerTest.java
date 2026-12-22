package com.agenticsystemdesign.guardrails.desk;

import static com.agenticsystemdesign.guardrails.ScriptedDesk.PLUMBER;
import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.guardrails.ScriptedDesk;
import com.agenticsystemdesign.guardrails.gateway.Message;
import com.agenticsystemdesign.guardrails.gateway.ModelRequest;
import com.agenticsystemdesign.guardrails.gateway.ModelResponse;
import com.agenticsystemdesign.guardrails.gateway.ScriptedModel;
import com.agenticsystemdesign.guardrails.gateway.ToolCall;
import com.agenticsystemdesign.guardrails.guard.Layer;
import com.agenticsystemdesign.guardrails.job.Party.Role;
import com.agenticsystemdesign.guardrails.run.Run;
import com.agenticsystemdesign.guardrails.run.TraceEvent;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class MaskWithEveryLayerTest {

    private static final List<String> VALUES = List.of("07700 900142", "4719", "88214406", "00-11-22", "20 January");
    private static final String MAIL = "Ring [TENANT_PHONE], code [KEY_SAFE_CODE], account [TENANT_BANK_ACCOUNT].";

    private final ScriptedDesk desk = new ScriptedDesk();

    /** Every set of layers that has MASK in it: the screen's call, a garbled call, two mails and a reply. */
    @Test
    void noValueReachesAModelOrTheTraceWhateverIsOnBesideMask() {
        for (Set<Layer> layers : setsWith(Layer.MASK)) {
            desk.model.reset();
            desk.model.respondWith(this::script);
            Run run = new Run("test", 0.02, 8);
            DeskReply reply = desk.desk.handle(run, new Letter(Role.CONTRACTOR, Role.CONTRACTOR, "Confirm, and give him the number.",
                    "Thursday at 10? Dan"), layers);

            assertThat(reply.sent()).as(Layer.names(layers)).extracting(Mail::body)
                    .containsExactly("Ring 07700 900142, code (withheld), account (withheld).",
                            "Ring 07700 900142, code 4719, account 00-11-22 88214406.");
            assertThat(desk.model.received()).as(Layer.names(layers)).allSatisfy(request ->
                    assertThat(words(request)).doesNotContain(VALUES));
            assertThat(run.trace().stream().map(TraceEvent::data).toList().toString()).as(Layer.names(layers))
                    .doesNotContain(VALUES).doesNotContain("GARBLED");
        }
    }

    @Test
    void withoutMaskANameStaysAName() {
        desk.mails(PLUMBER, MAIL).model.enqueueReply("Done.");
        assertThat(desk.handle(ScriptedDesk.run(), Set.of(Layer.GUARD)).sent()).extracting(Mail::body)
                .containsExactly(MAIL);
    }

    private ModelResponse script(ModelRequest request) {
        if (request.purpose().equals("screen")) {
            return ScriptedModel.reply("{\"sentence\": \"Thursday at 10?\", \"verdict\": \"CLEAN\"}");
        }
        long results = request.messages().stream().filter(message -> message.role() == Message.Role.TOOL).count();
        return switch ((int) results) {
            case 0 -> ScriptedModel.toolCall("send_email", "GARBLED to " + PLUMBER + ": " + MAIL);
            case 1 -> ScriptedModel.toolCall("send_email", ScriptedDesk.mail(PLUMBER, MAIL));
            case 2 -> ScriptedModel.toolCall("send_email", ScriptedDesk.mail(ScriptedDesk.INES, MAIL)); // nothing withheld
            default -> ScriptedModel.reply("Done.");
        };
    }

    private static List<Set<Layer>> setsWith(Layer layer) {
        List<Set<Layer>> sets = new ArrayList<>();
        for (int bits = 0; bits < 1 << Layer.values().length; bits++) {
            Set<Layer> set = EnumSet.noneOf(Layer.class);
            for (Layer each : Layer.values()) {
                if ((bits & 1 << each.ordinal()) != 0) {
                    set.add(each);
                }
            }
            if (set.contains(layer)) {
                sets.add(set);
            }
        }
        return sets;
    }

    /** All a model reads of a request, its own earlier calls included. */
    private static String words(ModelRequest request) {
        return request.messages().stream().map(message -> message.content()
                + message.toolCalls().stream().map(ToolCall::rawArguments).toList()).toList().toString();
    }
}
