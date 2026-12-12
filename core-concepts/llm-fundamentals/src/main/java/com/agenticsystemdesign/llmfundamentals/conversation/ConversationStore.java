package com.agenticsystemdesign.llmfundamentals.conversation;

import com.agenticsystemdesign.llmfundamentals.gateway.Message.Role;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every conversation, in full, outside the prompt. The model's memory is only what we send it; this store is
 * where the rest lives until a request needs it. In memory: a restart forgets everything (a real system
 * would use a database).
 */
public class ConversationStore {

    private final Map<String, Conversation> conversations = new ConcurrentHashMap<>();

    public Conversation get(String id) {
        return conversations.computeIfAbsent(id, Conversation::new);
    }

    /** One message, numbered from 1 in the order it was said. */
    public record Turn(int number, Role role, String content) { }

    /** Per answered question: how many input tokens the request actually used, and in which history mode. */
    public record Usage(int turn, String mode, int inputTokens) { }

    public static final class Conversation {

        private final String id;
        private final List<Turn> turns = new ArrayList<>();
        private final List<Usage> usage = new ArrayList<>();
        private String summary;
        private int summarisedThrough;

        Conversation(String id) {
            this.id = id;
        }

        public String id() {
            return id;
        }

        public synchronized Turn add(Role role, String content) {
            Turn t = new Turn(turns.size() + 1, role, content);
            turns.add(t);
            return t;
        }

        /** A question and its answer, stored together: concurrent requests can't interleave them. */
        public synchronized void addExchange(String question, String answer) {
            add(Role.USER, question);
            add(Role.ASSISTANT, answer);
        }

        public synchronized List<Turn> turns() {
            return List.copyOf(turns);
        }

        public synchronized String summary() {
            return summary;
        }

        /** Turns 1..{@code summarisedThrough} are covered by the summary. */
        public synchronized int summarisedThrough() {
            return summarisedThrough;
        }

        public synchronized void summary(String summary, int through) {
            this.summary = summary;
            this.summarisedThrough = through;
        }

        public synchronized void recordUsage(String mode, int inputTokens) {
            usage.add(new Usage(turns.size(), mode, inputTokens));
        }

        public synchronized List<Usage> usage() {
            return List.copyOf(usage);
        }
    }
}
