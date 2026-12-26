package com.agenticsystemdesign.memory.rival;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.Schema;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.run.Run;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * The rival: no memory at all, but everything the customer wrote, with dates, and all that this module knows
 * about reading it. One call, and nothing to keep. The prompt grows with the record.
 */
@Component
public class WholeRecord {

    private static final String RULES = """
            How to read these lines:
            - First decide which day the question is about: today, or an earlier time. Then use the line \
            that held on that day.
            - A later line ends an earlier one if it says for good that something is different for this \
            customer. A line with a date ("from 1 October") counts from that date.
            - A line that holds only for one visit, a week, a season or while something lasts ends nothing: \
            when it is over, the earlier line holds again.
            - A line about somebody else (a relative, a neighbour, a school), a memory of how it once was, a \
            question, a wish or an idea without a decision ends nothing and tells nothing about this customer.
            - When the piano moves to another address, the old way in (key, code, bell, who opens) and the \
            old place for the van end on that day too. Only lines about the new address tell them.
            - If no line that held on that day tells what was asked, it is not known.""";
    private static final String FIRST = """
            First list the lines that tell the thing asked (at most 5), oldest first: the number, the date \
            it holds from, and held: YES if it held on the day the question is about, ENDED if a later line \
            or a move had ended it by then, SHORT if it holds for a short time only, OTHER if it is about \
            somebody else, a memory or an idea. Then the numbers""";

    private final AnswerStep answers;

    public WholeRecord(AnswerStep answers) {
        this.answers = answers;
    }

    /** @param file only for the name and the day */
    public Answer answer(Run run, CustomerFile file, List<Message> messages, String question) {
        List<Sentence> record = messages.stream().flatMap(message -> message.sentences().stream()).toList();
        Schema line = new Schema().field("line", "integer").field("from", "string")
                .oneOf("held", List.of("YES", "ENDED", "SHORT", "OTHER"));
        Schema schema = new Schema().oneOf("day", List.of("TODAY", "EARLIER")).list("found", line, 5)
                .list("lines", "integer", 4).field("known", "boolean").field("answer", "string");
        String prompt = prompt(file, record, question);
        return answers.ask(run, ModelRequest.of("record", AnswerStep.SYSTEM, prompt, 350, schema), record,
                List.of());
    }

    static String prompt(CustomerFile file, List<Sentence> record, String question) {
        String everything = "Everything the customer wrote, oldest first:\n" + AnswerStep.dated(record);
        return AnswerStep.prompt(file, everything + "\n\n" + RULES, question, FIRST);
    }
}
