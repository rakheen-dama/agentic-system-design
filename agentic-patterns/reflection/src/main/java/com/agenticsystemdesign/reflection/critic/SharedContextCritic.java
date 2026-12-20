package com.agenticsystemdesign.reflection.critic;

import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.run.Run;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Without the pattern: the critic's question asked in the writer's own conversation, after the request and the draft.
 * Question, schema, repair and filter are the clean critic's, so only what it has read differs. The loop never uses it.
 */
@Component
public class SharedContextCritic {

    private final Critic critic;

    public SharedContextCritic(Critic critic) {
        this.critic = critic;
    }

    /** @param conversation the writer's messages, up to and including the draft */
    public Review review(Run run, List<Message> conversation, ReviewPacket packet) {
        List<Message> messages = new ArrayList<>(conversation);
        messages.add(Message.user(Critic.QUESTION));
        return critic.ask(run, "shared-critic", messages, packet);
    }
}
