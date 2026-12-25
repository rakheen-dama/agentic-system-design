package com.agenticsystemdesign.dataanalystagent.desk;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.agenticsystemdesign.dataanalystagent.desk.Reply.Status;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffSql;
import com.agenticsystemdesign.dataanalystagent.read.AlreadyChosen;
import com.agenticsystemdesign.dataanalystagent.support.WithDatabase;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** What becomes of a question when something goes wrong behind the desk. */
class DeskTest extends WithDatabase {

    private static final Person EDDA = new Person("Edda", Login.ALL);

    @Autowired private Desk desk;
    @Autowired private JdbcClient records;
    @MockitoSpyBean private OneOffSql oneOffSql;

    private Reply offered() {
        model.enqueueReply("{\"figures\": [\"takings\"]}");
        return desk.ask(EDDA, "What did families bring in last week?");
    }

    /** A mistake of ours isn't the question's fault: it ends as an answer, and the person can pick again. */
    @Test
    void whateverBreaksEndsAsAnAnswerAndTheChoiceIsGivenBack() {
        Reply asked = offered();
        UUID query = asked.offers().getLast().id();
        for (Throwable broken : List.of(new IllegalStateException("a bug"), new StackOverflowError())) {
            doThrow(broken).when(oneOffSql).answer(any(), any(), any());
            Reply reply = desk.choose(asked.question(), query);
            assertThat(reply.status()).isEqualTo(Status.BROKEN_OFF);
            assertThat(reply.text()).isEqualTo("Something went wrong here, and not with your question. It is kept.");
            assertThat(status(asked)).isEqualTo("BROKEN_OFF");
        }
        doThrow(new GateException(GateException.Kind.BUSY, "busy")).when(oneOffSql).answer(any(), any(), any());
        assertThatThrownBy(() -> desk.choose(asked.question(), query)).isInstanceOf(GateException.class);

        reset(oneOffSql);
        model.enqueueReply("SELECT 1");
        assertThat(desk.choose(asked.question(), query).status()).isEqualTo(Status.ANSWERED);
        assertThat(status(asked)).isEqualTo("ANSWERED");
    }

    /** Graded as a "no", a time-out would be right for a question that the data can't answer. */
    @Test
    void aQueryThatTakesTooLongIsNotANo() {
        doReturn(new OneOffAnswer.TooSlow()).when(oneOffSql).answer(any(), any(), any());
        Reply asked = offered();
        Reply slow = desk.choose(asked.question(), asked.offers().getLast().id());
        assertThat(slow.status()).isEqualTo(Status.STOPPED);
        assertThat(slow.text()).isEqualTo("No answer: the query took more than 5 seconds.");
    }

    @Test
    void ofFourClicksAtOnceOneIsAnswered() throws Exception {
        Reply asked = offered();
        Callable<Boolean> click = () -> {
            try {
                return desk.choose(asked.question(), asked.offers().getFirst().id()).status() == Status.ANSWERED;
            } catch (AlreadyChosen e) {
                return false;
            } catch (GateException busy) { // a login has three places
                return false;
            }
        };
        int answered = 0;
        try (var clicks = Executors.newFixedThreadPool(4)) {
            for (var one : clicks.invokeAll(Stream.generate(() -> click).limit(4).toList())) {
                answered += one.get() ? 1 : 0;
            }
        }
        assertThat(answered).isLessThanOrEqualTo(1);
        assertThat(records.sql("SELECT count(*) FROM desk.results WHERE question_id = ?").param(asked.question())
                .query(Integer.class).single()).isEqualTo(answered);
    }

    private String status(Reply reply) {
        return records.sql("SELECT status FROM desk.questions WHERE id = ?").param(reply.question()).query(String.class)
                .single();
    }
}
