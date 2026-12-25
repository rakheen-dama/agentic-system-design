package com.agenticsystemdesign.dataanalystagent.naive;

import com.agenticsystemdesign.dataanalystagent.answer.AnswerText;
import com.agenticsystemdesign.dataanalystagent.answer.AnswerText.Line;
import com.agenticsystemdesign.dataanalystagent.answer.Wording;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelRequest;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/** Has the model tell what a finished table says. It reads what a person would: every line, its gaps and the notes. */
@Component
public class ProseWriter {

    private static final String SYSTEM = "You write the short answer that a manager of Saltmarsh Cinemas reads above a "
            + "table of figures, in plain British English.";
    private static final String TASK =
            "Write one or two sentences that answer the question and say what stands out.";

    private final ModelGateway model;
    private final AnswerText answerText;
    private final Calendar calendar;

    public ProseWriter(ModelGateway model, AnswerText answerText, Calendar calendar) {
        this.model = model;
        this.answerText = answerText;
        this.calendar = calendar;
    }

    public String write(String question, Reading reading, List<Line> lines, Run run) {
        List<String> notes = new ArrayList<>(answerText.notes(reading));
        if (reading.period().to().equals(calendar.data().to())) {
            notes.add("The data ends with " + Wording.day(calendar.data().to()) + ".");
        }
        String table = lines.stream().map(ProseWriter::told).collect(Collectors.joining("\n"));
        String user = "Question: %s\n\n%s\n%s%s\n\n%s".formatted(question, Wording.title(reading), table,
                notes.isEmpty() ? "" : "\n\nNotes:\n- " + String.join("\n- ", notes), TASK);
        return model.complete(run, new ModelRequest("prose", List.of(Message.system(SYSTEM), Message.user(user)),
                List.of(), 250, false, null, 0.0)).content().strip();
    }

    private static String told(Line line) {
        return "- " + line.label() + (line.gaps().isEmpty() ? "" : " (" + line.gaps() + ")") + ": " + line.amount();
    }
}
