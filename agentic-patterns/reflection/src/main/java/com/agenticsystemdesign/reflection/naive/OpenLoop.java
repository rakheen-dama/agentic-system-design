package com.agenticsystemdesign.reflection.naive;

import com.agenticsystemdesign.reflection.brief.Brief;
import com.agenticsystemdesign.reflection.check.CodeChecks;
import com.agenticsystemdesign.reflection.critic.Review;
import com.agenticsystemdesign.reflection.gateway.Message;
import com.agenticsystemdesign.reflection.gateway.ModelGateway;
import com.agenticsystemdesign.reflection.loop.RunReport;
import com.agenticsystemdesign.reflection.run.Run;
import com.agenticsystemdesign.reflection.version.VersionHistory;
import com.agenticsystemdesign.reflection.write.Writer;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

/**
 * Without the pattern: "improve it", again and again, in the writer's own conversation, and the last version is the
 * result. Its versions are checked too, but only afterwards and only for the reader: nothing here acts on the checks.
 */
@Component
public class OpenLoop {

    static final int ROUNDS = 5;

    private static final Message IMPROVE =
            Message.user("Review your notice and improve it. Reply with the improved notice only.");

    private final Writer writer;
    private final ModelGateway models;

    public OpenLoop(Writer writer, ModelGateway models) {
        this.writer = writer;
        this.models = models;
    }

    public RunReport run(Run run, Brief brief, String startDraft) {
        String text = startDraft != null ? startDraft : writer.write(run, brief);
        List<Message> conversation = new ArrayList<>(Writer.conversation(brief));
        VersionHistory history = new VersionHistory();
        history.add(text, CodeChecks.check(brief, text), Review.NONE);
        for (int round = 1; round <= ROUNDS; round++) {
            conversation.add(Message.assistant(text));
            conversation.add(IMPROVE);
            text = models.complete(run, Writer.request("open-loop", conversation)).content();
            history.add(text, CodeChecks.check(brief, text), Review.NONE);
        }
        return RunReport.of(run, "OPEN_LOOP", history, history.versions().getLast(), null);
    }
}
