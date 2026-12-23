package com.agenticsystemdesign.personalassistant.task;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.personalassistant.gateway.Message;
import com.agenticsystemdesign.personalassistant.support.AssistantTestSupport;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** A saved turn comes back with Claude's own form of it, or the next step would lose its thinking. */
class ThinkingKeptHardeningTest extends AssistantTestSupport {

    @Autowired TaskStores tasks;

    @Test
    void aTurnIsReadBackWithItsSignedThinking() {
        TaskStore store = tasks.of(cellOf(newUser()));
        store.create("think-1", "book a table");
        int run = store.startRun("think-1", "r1");
        var replay = new Message.Replay("anthropic", "[{\"signature\":\"s\"}]", "prefix", 12);
        store.append("think-1", run, Message.user("Book a table."), "user-1");
        store.append("think-1", run, Message.assistant("Looking.", List.of()).withReplay(replay), "model-1");
        assertThat(store.history("think-1")).extracting(m -> m.message().replay()).containsExactly(null, replay);
    }

    @Test
    void aHistoryThatIsCutToFitGoesWithoutItsThinking() {
        var replay = new Message.Replay("anthropic", "[]", "prefix", 500);
        List<Message> history = List.of(Message.user("Book a table."),
                Message.assistant("Looking.").withReplay(replay), Message.assistant("Found two.").withReplay(replay));

        assertThat(ContextAssembler.window(history, 2_000)).isEqualTo(history);
        assertThat(ContextAssembler.window(history, 200)).hasSize(3).allMatch(m -> m.replay() == null);
    }
}
