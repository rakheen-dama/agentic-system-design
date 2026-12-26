package com.agenticsystemdesign.memory.answer;

import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.AgentProperties;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Schema;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.log.Sentences;
import com.agenticsystemdesign.memory.run.Run;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.springframework.stereotype.Component;

/**
 * Has the model answer, and shows the answer only with a sentence that was in its prompt. That the answer
 * follows from the sentence is not guaranteed: that is why the sentence and its date stand under it.
 */
@Component
public class AnswerStep {

    public static final String SYSTEM = """
            You help a piano tuner who is about to visit a customer. Answer the question only from the notes \
            you are given. Things change: what holds today may differ from what was said earlier. If the \
            notes don't tell, say that you don't know; don't guess.""";
    private static final int QUESTION_BYTES = 200;
    private static final int REPLY_TOKENS = 120;
    /** Labels, dates and instructions of a file whose lines are all taken. A test measures it. */
    static final int AROUND_THE_SENTENCES = 1_420;

    private record Reply(List<Long> lines, Boolean known, String answer) {

        /** Half a reply is not a "no": with a field missing we don't know what the model wanted to say. */
        boolean isWhole() {
            return lines != null && known != null && (!known || answer != null && !answer.isBlank());
        }
    }

    private final ModelGateway model;
    private final Lookup lookup;

    public AnswerStep(ModelGateway model, Lookup lookup, AgentProperties agent) {
        this.model = model;
        this.lookup = lookup;
        if (largestCall() > agent.model().contextWindow()) {
            throw new IllegalStateException("a full file can take %d tokens, and the window has %d"
                    .formatted(largestCall(), agent.model().contextWindow()));
        }
    }

    /** A sentence never has more tokens than bytes. So this holds for every customer, whatever they write. */
    static int largestCall() {
        int sentences = Subject.values().length * CustomerFile.LINES_PER_SUBJECT + Lookup.MOST;
        return sentences * Sentences.MAX_BYTES + AROUND_THE_SENTENCES + QUESTION_BYTES + REPLY_TOKENS;
    }

    public Answer answer(Run run, CustomerFile file, String question) {
        return answer(run, file, lookup.find(file, question), question);
    }

    /** @param matches sentences outside the file that have the question's words */
    public Answer answer(Run run, CustomerFile file, List<Sentence> matches, String question) {
        String notes = """
                The customer's file:
                %s

                Lines outside the file that match the question. They may be about somebody else, or no \
                longer hold:
                %s""".formatted(file.print(false), matches.isEmpty() ? "(none)" : dated(matches));
        Schema schema = new Schema().list("lines", "integer", 4).field("known", "boolean")
                .field("answer", "string");
        List<Sentence> read = Stream.concat(file.sentences().stream(), matches.stream()).toList();
        return ask(run, ModelRequest.of("answer", SYSTEM, prompt(file, notes, question, "Give the numbers"),
                REPLY_TOKENS, schema), read, file.notes());
    }

    /** Every version asks here before its first model call. */
    public static String checked(String question) {
        if (question == null || question.isBlank() || Sentences.bytes(question) > QUESTION_BYTES
                || question.chars().anyMatch(Character::isISOControl)) {
            throw Refused.badRequest("a question has 1 to %d bytes, on one line".formatted(QUESTION_BYTES));
        }
        return question;
    }

    /** @param ask how the last instruction starts: a prompt may ask for something else first */
    public static String prompt(CustomerFile file, String notes, String question, String ask) {
        return """
                Today is %s. The customer is %s.

                %s

                The tuner asks: %s

                %s of the lines you rely on, whether the notes tell it (known), and the answer in one short \
                sentence with only what was asked.""".formatted(Sentence.day(file.day()), file.name(), notes,
                checked(question).strip(), ask);
    }

    /** One line for each sentence, as the model reads them. */
    public static String dated(List<Sentence> sentences) {
        return sentences.stream().map(sentence -> "[%d] %s: \"%s\"".formatted(sentence.id(),
                Sentence.day(sentence.on()), sentence.text())).collect(Collectors.joining("\n"));
    }

    /**
     * @param inPrompt the sentences that the model has read: a number that isn't one of theirs is dropped,
     *                 and an answer without any left isn't shown
     * @throws ModelException if the reply can't be read: a failure, and never "the file doesn't say"
     */
    public Answer ask(Run run, ModelRequest request, List<Sentence> inPrompt, List<String> notes) {
        Reply reply = Schema.read(model.complete(run, request), Reply.class).filter(Reply::isWhole)
                .orElseThrow(ModelException::unreadable);
        List<Sentence> cited = inPrompt.stream().distinct()
                .filter(sentence -> reply.lines().contains(sentence.id())).toList();
        if (!reply.known() || cited.isEmpty()) {
            return new Answer(false, "The file doesn't say.", List.of(), notes, run.id());
        }
        return new Answer(true, reply.answer().strip(), cited, notes, run.id());
    }
}
