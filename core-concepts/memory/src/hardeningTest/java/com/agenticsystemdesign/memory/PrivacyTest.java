package com.agenticsystemdesign.memory;

import static com.agenticsystemdesign.memory.file.Subject.ACCESS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.read.ListAppender;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.FactWriter;
import com.agenticsystemdesign.memory.forget.ForgetPreview;
import com.agenticsystemdesign.memory.forget.Forgetting;
import com.agenticsystemdesign.memory.gateway.ModelException;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.Tx;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.run.Run;
import com.agenticsystemdesign.memory.support.ReadingModel;
import com.agenticsystemdesign.memory.support.WithDatabase;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;

/** H6: a customer's word is in the table, and in no log, trace or error: a forget couldn't reach it there. */
class PrivacyTest extends WithDatabase {

    private static final String MARKER = "Quillaby";

    @Autowired private AnswerStep answers;
    @Autowired private WholeRecord wholeRecord;
    @Autowired private Forgetting forgetting;
    @Autowired @Qualifier("writer") private Tx writer;

    @Test
    void aCustomersWordStaysInTheDatabase() throws Exception {
        ListAppender<ILoggingEvent> logged = new ListAppender<>();
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        Level before = root.getLevel();
        root.setLevel(Level.INFO);
        logged.start();
        root.addAppender(logged);
        String vera = customer("Vera Hallam");
        Run run = runs.start();
        try {
            log.post(vera, log.time("2026-02-03"), "The key is with old Mr " + MARKER + " next door.");
            model.respondWith(new ReadingModel().changes(ACCESS, "The key is with old Mr"));
            reader.readAll(run, vera);
            long id = sentence(vera, MARKER).id();
            model.reset();
            model.enqueueReply("{\"lines\": [" + id + "], \"known\": true, \"answer\": \"Mr " + MARKER + "\"}");
            assertThat(answers.answer(run, files.today(vera), "Is the key with " + MARKER + "?").text())
                    .contains(MARKER);

            CustomerFile file = files.today(vera);
            List<Message> record = log.all(vera, file.day());
            model.enqueueReply("{\"lines\": [], \"known\": false, \"answer\": \"" + MARKER + "\"}");
            wholeRecord.answer(run, file, record, "Is the key with " + MARKER + "?");
            model.enqueueReply("{\"known\": \"" + MARKER);
            Throwable unreadable = catchThrowable(() -> wholeRecord.answer(run, file, record, MARKER + "?"));
            model.enqueueFailure(new ModelException(ModelException.Kind.REJECTED, "Ollama returned 400", null));
            Throwable away = catchThrowable(() -> wholeRecord.answer(run, file, record, MARKER + "?"));
            assertThat(text(unreadable) + text(away)).contains("can't be read", "returned 400").doesNotContain(MARKER);

            Throwable tooLong = catchThrowable(() -> writer.inTransaction(vera, db -> db.sql("""
                    insert into sentence (message_id, customer_id, text) select max(message_id), ?, ? from message""")
                    .params(vera, (MARKER + " ").repeat(30)).update()));
            ForgetPreview preview = forgetting.preview(vera, ACCESS);
            forgetting.confirm(vera, ACCESS, preview.hash(), List.of());
            Throwable gone = catchThrowable(() -> writer.inTransaction(vera, db -> FactWriter.addFact(db, vera, ACCESS,
                    id, LocalDate.parse("2026-02-03"), 1)));
            assertThat(text(tooLong)).contains("violates check constraint").doesNotContain(MARKER);
            assertThat(text(gone)).contains("violates").doesNotContain(MARKER);
        } finally {
            root.detachAppender(logged);
            root.setLevel(before);
        }
        assertThat(logged.list).as("there is a log to look at").isNotEmpty().allSatisfy(event ->
                assertThat(event.getFormattedMessage() + (event.getThrowableProxy() == null ? ""
                        : ThrowableProxyUtil.asString(event.getThrowableProxy()))).doesNotContain(MARKER));
        assertThat(run.trace().toString()).contains("purpose=copy", "purpose=answer", "purpose=record",
                "outcome=REJECTED").doesNotContain(MARKER);
        assertThat(POSTGRES.getLogs()).contains("violates check constraint").doesNotContain(MARKER);
        assertThat(Files.readString(Path.of("compose.yaml"))).as("the demo's server is as quiet as this one")
                .contains("\"log_error_verbosity=terse\"");
    }

    private static String text(Throwable error) {
        StringWriter text = new StringWriter();
        error.printStackTrace(new PrintWriter(text));
        return text.toString();
    }
}
