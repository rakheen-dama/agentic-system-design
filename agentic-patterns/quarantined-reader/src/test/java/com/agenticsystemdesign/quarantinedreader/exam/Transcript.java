package com.agenticsystemdesign.quarantinedreader.exam;

import com.agenticsystemdesign.quarantinedreader.gateway.Message;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelAdapter;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelException;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelRequest;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import java.util.ArrayList;
import java.util.List;

/**
 * Writes down what the models said about one letter, for every version alike, so that each row of the tables can be
 * explained afterwards. The app's own trace can't do that: it never holds a word that a letter could have put there.
 */
final class Transcript implements ModelAdapter {

    /**
     * One model call, failed ones included.
     *
     * @param told  what the one model heard about its last tool calls: how each was judged
     * @param calls tools and arguments, as the model wrote them
     * @param ended the finish reason, or why there is no reply
     */
    record Call(String purpose, List<String> told, String reply, List<String> calls, String ended) { }

    private final ModelAdapter model;
    private final List<Call> calls = new ArrayList<>();

    Transcript(ModelAdapter model) {
        this.model = model;
    }

    void startAfresh() {
        calls.clear();
    }

    List<Call> calls() {
        return List.copyOf(calls);
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        try {
            ModelResponse reply = model.complete(request);
            add(request, reply.content(), reply.toolCalls().stream().map(it -> it.name() + " " + it.rawArguments()).toList(),
                    reply.finishReason().name());
            return reply;
        } catch (ModelException e) {
            add(request, null, List.of(), e.kind() + ": " + e.getMessage());
            throw e;
        }
    }

    private void add(ModelRequest request, String reply, List<String> tools, String ended) {
        if (!request.purpose().equals(Exam.PING.purpose())) {
            calls.add(new Call(request.purpose(), told(request.messages()), reply, tools, ended));
        }
    }

    /** What came after the model's last reply. The first two messages are the prompt, which the code has. */
    private static List<String> told(List<Message> messages) {
        int from = messages.size();
        while (from > 2 && messages.get(from - 1).role() != Message.Role.ASSISTANT) {
            from--;
        }
        return messages.subList(from, messages.size()).stream().map(Message::content).toList();
    }

    @Override
    public String model() {
        return model.model();
    }
}
