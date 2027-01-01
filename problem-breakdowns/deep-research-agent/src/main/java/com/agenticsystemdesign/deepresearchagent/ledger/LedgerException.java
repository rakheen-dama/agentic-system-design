package com.agenticsystemdesign.deepresearchagent.ledger;

import java.sql.SQLException;
import org.postgresql.util.PSQLException;
import org.springframework.core.NestedRuntimeException;

/**
 *  The ledger didn't take it, or can't be reached. No SQL, no text of the driver's and no cause: a message
 * can quote both.
 */
public class LedgerException extends RuntimeException {

    private final boolean away;

    private LedgerException(boolean away, String message) {
        super(message);
        this.away = away;
    }

    /** Postgres didn't answer. Otherwise it refused what we wrote, and that is a mistake of ours. */
    public boolean isAway() {
        return away;
    }

    static LedgerException of(NestedRuntimeException e) {
        if (!(e.getMostSpecificCause() instanceof SQLException sql) || sql.getSQLState() == null
                || sql.getSQLState().matches("(08|53|57).*")) { // no connection, no room, shutting down
            return new LedgerException(true, "the ledger can't be reached");
        }
        String rule = sql instanceof PSQLException postgres && postgres.getServerErrorMessage() != null
                ? postgres.getServerErrorMessage().getConstraint() : null;
        return new LedgerException(false, "the ledger refused a row: " + sql.getSQLState()
                + (rule == null ? "" : " " + rule));
    }
}
