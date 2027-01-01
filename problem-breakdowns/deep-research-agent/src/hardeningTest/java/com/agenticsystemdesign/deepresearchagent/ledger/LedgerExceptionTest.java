package com.agenticsystemdesign.deepresearchagent.ledger;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/** Postgres is away, or has refused what we wrote: a 503 that passes, or a mistake of ours. */
class LedgerExceptionTest {

    @Test
    void noConnectionNoRoomAndShuttingDownAreOutages() {
        for (String state : List.of("08006", "53300", "57P01")) {
            assertThat(of(state).isAway()).as(state).isTrue();
        }
        assertThat(of(null).isAway()).as("no state at all").isTrue();
        for (String state : List.of("23505", "P0001", "42501", "22P05")) {
            assertThat(of(state).isAway()).as(state).isFalse();
            assertThat(of(state)).hasMessage("the ledger refused a row: " + state).hasNoCause();
        }
    }

    private static LedgerException of(String state) {
        return LedgerException.of(new DataAccessResourceFailureException("insert into", new SQLException("SECRET", state)));
    }
}
