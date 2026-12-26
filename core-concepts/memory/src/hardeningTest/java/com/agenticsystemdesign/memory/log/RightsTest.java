package com.agenticsystemdesign.memory.log;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.agenticsystemdesign.memory.support.WithDatabase;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;

/** H1: one attempt for each right that a login doesn't have. The statements would change nothing even if they ran. */
class RightsTest extends WithDatabase {

    private static final String REMARK = "insert into remark (customer_id, subject, forgotten_through, sentence_id";

    @Autowired private JdbcClient assistant;
    @Autowired @Qualifier("writer") private Tx writer;
    @Autowired @Qualifier("tidyUpLogin") private Tx tidyUpLogin;
    @Autowired @Qualifier("eraser") private Tx eraser;

    @Test
    void whoAnswersCanOnlyRead() {
        refuse(sql -> assistant.sql(sql).update(), "insert into message (customer_id, said_at) values ('x', now())",
                "insert into sentence (message_id, customer_id, text) values (0, 'x', 'x')",
                "insert into fact (customer_id, subject, forgotten_through, starts_on) values ('x', 'PITCH', 0, now())",
                REMARK + ") values ('x', 'PITCH', 0, 0)", "update fact set struck_at = now() where false",
                "update remark set settled_at = now() where false", "update message set state = 'READ' where false",
                "update subject set forgotten_through = 1 where false", "delete from sentence where false");
    }

    @Test
    void whoWritesCannotEditDeleteOrMoveADate() {
        refuse(as(writer), "update sentence set text = 'x' where false", "delete from sentence where false",
                "delete from message where false", "update message set said_at = now() where false",
                "delete from fact where false", "update fact set starts_on = now() where false",
                "update fact set sentence_id = 0 where false", "update fact set subject = 'PITCH' where false",
                "update remark set in_file = true where false", "delete from remark where false",
                "update subject set forgotten_through = 0 where false", "delete from subject where false",
                "truncate sentence cascade");
    }

    @Test
    void theTidyUpCanOnlyPointAndNotSayMore() {
        refuse(as(tidyUpLogin), "insert into fact (customer_id, subject, forgotten_through, starts_on) "
                        + "values ('x', 'PITCH', 0, now())",
                REMARK + ", in_file) values ('x', 'PITCH', 0, 0, true)",
                REMARK + ", place) values ('x', 'ACCESS', 0, 0, 1)",
                REMARK + ", settled_at) values ('x', 'PITCH', 0, 0, now())",
                "update remark set in_file = true where false", "update remark set settled_at = now() where false",
                "update fact set struck_at = now() where false", "update message set state = 'READ' where false",
                "insert into sentence (message_id, customer_id, text) values (0, 'x', 'x')",
                "delete from sentence where false", "delete from remark where false",
                "update subject set forgotten_through = 0 where false");
    }

    @Test
    void whoForgetsCannotWriteAnythingNew() {
        refuse(as(eraser), "insert into sentence (message_id, customer_id, text) values (0, 'x', 'x')",
                "update sentence set text = 'x' where false",
                "insert into fact (customer_id, subject, forgotten_through, starts_on) values ('x', 'PITCH', 0, now())",
                REMARK + ") values ('x', 'PITCH', 0, 0)", "update fact set struck_at = null where false",
                "delete from fact where false", "delete from remark where false", "delete from message where false",
                "update subject set name = 'PITCH' where false", "delete from subject where false");
    }

    private static Consumer<String> as(Tx login) {
        return sql -> login.of("x", db -> db.sql(sql).update());
    }

    private static void refuse(Consumer<String> login, String... statements) {
        for (String sql : statements) {
            assertThatThrownBy(() -> login.accept(sql)).as(sql).rootCause().hasMessageContaining("permission denied");
        }
    }
}
