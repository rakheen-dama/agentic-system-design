package com.agenticsystemdesign.memory.file;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.support.WithDatabase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the tables themselves refuse, even from the superuser: rows that no code of the app writes today. */
class SchemaTest extends WithDatabase {

    private static final String FACT =
            "insert into fact (customer_id, subject, forgotten_through, sentence_id, starts_on, place) values ";

    private String vera;
    private long sentence;

    @BeforeEach
    void veraHasWritten() {
        vera = customer("Vera Hallam");
        log.post(vera, at("2026-02-03T10:00:00Z"), "The key is under the blue flowerpot.");
        sentence = sentence(vera, "flowerpot").id();
    }

    @Test
    void aFactNeedsASentenceAndItsPlace() {
        refused(FACT + "('%s', 'PITCH', 0, null, now(), null)", "a_new_fact_has_a_sentence");
        refused(FACT + "('%s', 'ACCESS', 0, " + sentence + ", now(), null)", "a_key_belongs_to_a_place");
        refused(FACT + "('%s', 'PITCH', 0, " + sentence + ", now(), 1)", "a_key_belongs_to_a_place");
        refused(FACT + "('%s', 'ACCESS', 0, " + sentence + ", now(), 0)", "fact_place_check");
    }

    @Test
    void aSentenceIsShortOnOneLineAndInItsCustomersMessage() {
        String sql = "insert into sentence (message_id, customer_id, text) select max(message_id), '%s', ";
        refused(sql + "repeat('x', 181) from message", "sentence_text_check");
        refused(sql + "repeat('क', 61) from message", "sentence_text_check");
        refused(sql + "E'one\\ntwo' from message", "sentence_text_check");
        String tom = customer("Tom Garrity");
        assertThatThrownBy(() -> superuser().sql((sql + "'x' from message").formatted(tom)).update())
                .hasMessageContaining("sentence_message_id_customer_id_fkey");
    }

    @Test
    void aSentenceIsRemarkedOnceForEachSubject() {
        String sql = "insert into remark (customer_id, subject, forgotten_through, sentence_id) values ('%s', 'ACCESS', 0, "
                + sentence + ")";
        superuser().sql(sql.formatted(vera)).update();
        refused(sql, "remark_sentence_id_subject_key");
    }

    private void refused(String sql, String rule) {
        assertThatThrownBy(() -> superuser().sql(sql.formatted(vera)).update()).as(sql).hasMessageContaining(rule);
    }
}
