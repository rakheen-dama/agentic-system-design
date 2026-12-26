package com.agenticsystemdesign.memory.naive;

import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Schema;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Without the fix: the model writes down what it finds worth remembering, and the notes go into the prompt.
 * Nothing says when a note began, whether it still holds, or which message it came from. In memory only.
 */
@Component
public class PlainNotes {

    private static final String KEEP = "You keep the memory of a piano tuning business. Write down what is "
            + "worth remembering about this customer from their message, as short notes.";
    private static final String ANSWER = "You help a piano tuner before a visit. Answer the question in one "
            + "short sentence, from what you remember about the customer.";
    private static final String TIDY = "You tidy the memory of a piano tuning business. Merge duplicates, "
            + "remove what is out of date, and keep every fact that still holds. Reply with the tidied notes.";

    private record Notes(List<String> notes) { }

    private final ModelGateway model;
    private final Map<String, List<String>> memory = new ConcurrentHashMap<>();

    public PlainNotes(ModelGateway model) {
        this.model = model;
    }

    /** Makes the notes again from all messages: a few more for each. */
    public List<String> remember(Run run, String customer, List<Message> messages) {
        List<String> notes = new ArrayList<>();
        for (Message message : messages) {
            write(run, "note", KEEP, "Customer's message:\n" + message.text(), 200).ifPresent(notes::addAll);
        }
        memory.put(customer, List.copyOf(notes));
        return notes(customer);
    }

    public String ask(Run run, String customer, String name, String question) {
        String prompt = "What you remember about " + name + ":\n" + list(customer) + "\n\nQuestion: "
                + question;
        return model.complete(run, ModelRequest.of("notes-answer", ANSWER, prompt, 80, null)).content();
    }

    /** The agent that tidies its own memory. What it leaves out is gone, and nobody is told. */
    public List<String> tidy(Run run, String customer, String name) {
        String prompt = "Notes about " + name + ", oldest first:\n" + list(customer);
        memory.put(customer, List.copyOf(write(run, "notes-tidy", TIDY, prompt, 500)
                .orElseThrow(ModelException::unreadable)));
        return notes(customer);
    }

    /** Deletes the notes with these words. The messages still have them. */
    public List<String> forget(String customer, String words) {
        memory.put(customer, notes(customer).stream().filter(note -> !note.contains(words)).toList());
        return notes(customer);
    }

    public List<String> notes(String customer) {
        return memory.getOrDefault(customer, List.of());
    }

    public void clear() {
        memory.clear();
    }

    private String list(String customer) {
        return notes(customer).stream().map(note -> "- " + note).collect(Collectors.joining("\n"));
    }

    /** Empty if the reply can't be read. */
    private Optional<List<String>> write(Run run, String purpose, String system, String prompt, int limit) {
        Schema schema = new Schema().list("notes", "string", null);
        ModelRequest request = ModelRequest.of(purpose, system, prompt, limit, schema);
        Optional<List<String>> written = Schema.read(model.complete(run, request), Notes.class)
                .map(Notes::notes);
        if (written.isEmpty()) {
            run.record("UNREADABLE", Map.of("purpose", purpose)); // nobody is told, but the trace has it
        }
        return written;
    }
}
