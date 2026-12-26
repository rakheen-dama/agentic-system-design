package com.agenticsystemdesign.memory.read;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelGateway;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Schema;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.read.Verdict.About;
import com.agenticsystemdesign.memory.read.Verdict.File;
import com.agenticsystemdesign.memory.read.Verdict.Time;
import com.agenticsystemdesign.memory.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Has the model describe one sentence: whose situation, when it holds, and how it compares with the file. */
@Component
public class JudgeStep {

    static final String SYSTEM = "You keep the customer file of a piano tuning workshop. A customer has "
            + "written. You compare one line of the message with what the file says, and say what the line "
            + "does to the file.";

    private final ModelGateway model;

    public JudgeStep(ModelGateway model) {
        this.model = model;
    }

    /**
     * @param known what the file says about the subject, or null
     * @return empty if the reply can't be read
     */
    public Optional<Verdict> judge(Run run, Subject subject, Sentence known, Message message,
                                   Sentence sentence) {
        List<DatesInText.Found> dates = DatesInText.in(sentence.text(), sentence.on());
        // Only a sentence with exactly one date can say from which day it holds.
        String from = dates.size() == 1 ? dates.getFirst().words() : null;
        List<Time> times = new ArrayList<>(List.of(Time.values()));
        if (from == null) {
            times.remove(Time.FROM_DATE);
        }
        Schema schema = new Schema().oneOf("about", List.of(About.values())).oneOf("time", times);
        if (known != null) {
            schema.oneOf("file", List.of(File.values()));
        }
        ModelRequest request = ModelRequest.of("judge", SYSTEM,
                prompt(subject, known, message, sentence, times, from), 60, schema);
        return Schema.read(model.complete(run, request), Verdict.class)
                .filter(says -> says.about() != null && times.contains(says.time())
                        && (says.file() == null) == (known == null));
    }

    private static String prompt(Subject subject, Sentence known, Message message, Sentence sentence,
                                 List<Time> times, String from) {
        String two = """
                Subject: %s, %s, for this customer's piano.
                The file says: %s
                The customer wrote: "%s"
                The line to judge: "%s"

                Answer %s questions about the line:
                1. about: whose situation does the line describe? THIS_CUSTOMER, or OTHER (a relative, \
                a neighbour, a former teacher, a school, anybody or anything else).
                2. time: when does it hold? %s.""".formatted(subject, subject.what(),
                known == null ? "nothing yet" : "\"" + known.text() + "\"", message.text(), sentence.text(),
                known == null ? "two" : "three",
                times.stream().map(time -> time + " (" + meaning(time, from) + ")")
                        .collect(Collectors.joining(", ")));
        return known == null ? two : two + """

                3. file: compared with what the file says about %1$s, the line says: SAME (the same in \
                other words, or nothing about %1$s), DIFFERENT (the file is wrong or out of date if the line \
                is right), EXTRA (one more detail; the file stays right).""".formatted(subject.what());
    }

    private static String meaning(Time time, String from) {
        return switch (time) {
            case NOW_ON -> "for good, from now on; also when something has stopped or is gone";
            case FROM_DATE -> "for good, from " + from + ", the date in the line";
            case SHORT_TIME -> "only this visit, this week, until some day soon, or while something lasts";
            case LONG_AGO -> "only a memory of how it once was";
            case OPEN -> "a question, a wish, an idea, a plan without a decision";
        };
    }
}
