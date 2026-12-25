package com.agenticsystemdesign.dataanalystagent.oneoff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.dataanalystagent.compile.OneOffQuery;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.GateException;
import com.agenticsystemdesign.dataanalystagent.gate.GateException.Kind;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse.Usage;
import com.agenticsystemdesign.dataanalystagent.gateway.Price;
import com.agenticsystemdesign.dataanalystagent.gateway.Retry;
import com.agenticsystemdesign.dataanalystagent.gateway.ScriptedModel;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.Asks;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.GaveUp;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.No;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffAnswer.TooSlow;
import com.agenticsystemdesign.dataanalystagent.read.Period;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.time.Duration;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

/** What a model can answer instead of a plain statement, and what the gate can say to it. */
class OneOffRepliesTest {

    private static final Calendar CALENDAR = new Calendar(LocalDate.of(2026, 4, 14),
            new Period(LocalDate.of(2026, 1, 2), LocalDate.of(2026, 4, 13)));

    private final SqlPrompt prompt = new SqlPrompt(CALENDAR);
    private final ScriptedModel model = new ScriptedModel();
    private Kind gateSays;

    @Test
    void theStatementIsFoundInWhatTheModelWroteAroundIt() {
        for (String reply : List.of("SELECT 1", " SELECT 1 ;\n", "```sql\nSELECT 1;\n```", "```\nSELECT 1\n```",
                "```PostgreSQL\nSELECT 1```", "Here it is:\n```sql\nSELECT 1;\n```\nIt adds up the takings.")) {
            assertThat(prompt.statement(reply)).as(reply).isEqualTo("SELECT 1");
        }
        assertThat(prompt.statement("```")).isEqualTo("```");
        assertThat(prompt.statement("")).isEmpty();
    }

    @Test
    void aNoAndAQuestionComeWithoutTheModelsWords() {
        model.enqueueReply("NO: there is no data for February 2026").enqueueReply("```\nASK: takings or box office?\n```");
        assertThat(answer()).isEqualTo(new No());
        assertThat(answer()).isEqualTo(new Asks());
    }

    /** Cut before its WHERE, this one would run, and add up the whole year. */
    @Test
    void aStatementThatWasCutOffNeverRuns() {
        model.enqueue(request -> new ModelResponse("scripted", "SELECT sum(takings) FROM order_facts", "", List.of(),
                FinishReason.LENGTH, new Usage(0, 900, 0, 0), 0, -1, 0));
        assertThat(answer()).isEqualTo(new GaveUp(1, "the query was too long"));
    }

    @Test
    void onlyWhatTheModelCanMendGoesBackToIt() {
        gateSays = Kind.TOO_SLOW;
        assertThat(answer()).isEqualTo(new TooSlow());
        for (Kind notTheQuerysFault : List.of(Kind.BUSY, Kind.AWAY)) {
            gateSays = notTheQuerysFault;
            assertThatThrownBy(this::answer).isInstanceOf(GateException.class);
        }
        assertThat(model.received()).as("one call each").hasSize(3);

        for (Kind mendable : List.of(Kind.REFUSED, Kind.TOO_BIG)) {
            model.reset();
            gateSays = mendable;
            assertThat(answer()).isEqualTo(new GaveUp(3, "PostgreSQL refused it: why"));
            List<Message> last = model.received().getLast().messages();
            assertThat(last).extracting(Message::role).containsExactly(Message.Role.SYSTEM, Message.Role.USER,
                    Message.Role.ASSISTANT, Message.Role.USER, Message.Role.ASSISTANT, Message.Role.USER);
            assertThat(last.getLast().content())
                    .isEqualTo("PostgreSQL refused it: why\nWrite the whole statement again, corrected.");
        }
    }

    @Test
    void theDatesInThePromptComeFromTheCalendar() {
        String user = prompt.messages("Why?").getLast().content();
        assertThat(user).startsWith("Tables:\nCREATE TABLE order_facts (").endsWith("""

                Today is Tuesday 14 April 2026. The data ends with Monday 13 April 2026.
                Last weekend: Saturday 11 and Sunday 12 April 2026. Last week: Monday 6 to Sunday 12 April 2026. \
                Last month: March 2026.

                Question: Why?""");
        Calendar may = new Calendar(LocalDate.of(2026, 5, 5), CALENDAR.data());
        assertThat(new SqlPrompt(may).messages("Why?").getLast().content())
                .contains("Last week: Monday 27 April to Sunday 3 May 2026.");
    }

    private OneOffAnswer answer() {
        ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
                new Retry(1, Duration.ZERO, Duration.ZERO));
        Gate gate = new Gate(null, null) {
            @Override
            public JsonNode plan(OneOffQuery query) {
                throw new GateException(gateSays, "why");
            }
        };
        PlanCheck check = new PlanCheck(new Schema(Map.of(), Set.of()));
        return new OneOffSql(prompt, new QueryWriter(gateway), check, gate).answer("Why?", Login.ALL,
                new Run("run", 1.00, 8));
    }
}
