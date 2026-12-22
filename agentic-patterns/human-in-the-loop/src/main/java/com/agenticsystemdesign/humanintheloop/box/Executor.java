package com.agenticsystemdesign.humanintheloop.box;

import com.agenticsystemdesign.humanintheloop.action.ActionType;
import com.agenticsystemdesign.humanintheloop.action.Order;
import com.agenticsystemdesign.humanintheloop.action.TheatreActions;
import com.agenticsystemdesign.humanintheloop.card.Proposal;
import com.agenticsystemdesign.humanintheloop.desk.DeskSteps;
import java.sql.SQLException;
import java.util.Optional;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Carries out one decided version, in one transaction: at most once, and only while the facts are the ones it was judged
 * on. It takes no parameters of the action, so nobody can hand it other ones than those that were decided on.
 */
@Component
public class Executor implements DeskSteps.Execute {

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final DeskRecords records;
    private final Theatre theatre;

    Executor(JdbcClient jdbc, PlatformTransactionManager transactions, DeskRecords records, Theatre theatre) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(transactions);
        this.records = records;
        this.theatre = theatre;
    }

    @Override
    public DeskSteps.Execution execute(String proposalId, int version) {
        try {
            return transaction.execute(status -> {
                Proposal p = records.proposal(proposalId, version).orElseThrow().proposal();
                Order order = theatre.lock(records.run(p.runId()).orElseThrow().orderId());
                // After the lock: a second attempt waits there for the first one, and then finds what it did.
                Optional<String> before = jdbc.sql("select result from executions where proposal_id = :id")
                        .param("id", proposalId).query(String.class).optional();
                if (before.isPresent()) {
                    return new DeskSteps.Execution(before.get(), null);
                }
                ActionType action = TheatreActions.find(p.action()).orElseThrow();
                if (!action.facts().apply(p.params(), order).equals(p.facts())) {
                    return new DeskSteps.Execution(null, null);
                }
                String result = action.done().apply(p.params());
                // Its foreign key points at a decision to run exactly this version: without one, the database refuses.
                jdbc.sql("insert into executions (proposal_id, version, result) values (:id, :version, :result)")
                        .param("id", proposalId).param("version", version).param("result", result).update();
                Order after = action.apply().apply(p.params(), order);
                if (!after.equals(order)) {
                    theatre.save(after);
                }
                return new DeskSteps.Execution(result, null);
            });
        } catch (DataIntegrityViolationException e) {
            // Only orders.refund_within_paid is final: the order can't take this refund, however often it is tried. It
            // rolled back. Anything else may pass, so it is thrown, and the step runs again.
            if (!(e.getMostSpecificCause() instanceof SQLException sql && "23514".equals(sql.getSQLState())
                    && sql.getMessage().contains("refund_within_paid"))) {
                throw e;
            }
            return new DeskSteps.Execution(null, "the order's records refused it");
        }
    }
}
