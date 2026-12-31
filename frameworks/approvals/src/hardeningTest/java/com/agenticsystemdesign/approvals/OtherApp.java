package com.agenticsystemdesign.approvals;

import dev.langchain4j.test.mock.MockChatModel;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Another process that answers one card, and may die on the way. Arguments: database, card, where it stops. */
final class OtherApp {

    enum Stop { BEFORE_THE_MONEY, MONEY_BUT_NOT_THE_CARD, AFTER_THE_MONEY, AFTER_A_NO, NEVER }

    static final int KILLED = 137;

    private OtherApp() { }

    public static void main(String[] args) {
        Stop at = Stop.valueOf(args[2]);
        try (Theatre theatre = new Theatre(args[0])) {
            theatre.cards = new Cards(theatre.jdbc) {
                @Override
                public void result(String id, String result) {
                    dieIf(at == Stop.MONEY_BUT_NOT_THE_CARD);
                    super.result(id, result);
                }
            };
            theatre.office = new BoxOffice(theatre.jdbc, theatre.transaction, theatre.cards) {
                @Override
                public String refund(String orderId, int pounds, String card, int read) {
                    dieIf(at == Stop.BEFORE_THE_MONEY);
                    String result = super.refund(orderId, pounds, card, read);
                    // By hand the click's own transaction is still open here: the money isn't there yet.
                    dieIf(at == Stop.AFTER_THE_MONEY
                            && !TransactionSynchronizationManager.isActualTransactionActive());
                    return result;
                }
            };
            if (at == Stop.AFTER_A_NO) {
                theatre.no(args[1], MockChatModel.thatResponds(request -> {
                    dieIf(true);
                    return null;
                }));
            }
            System.out.println(theatre.yes(args[1], 1).result());
            dieIf(at == Stop.AFTER_THE_MONEY);
        } catch (Conflict e) {
            System.out.println(e.getMessage());
        }
    }

    /** As kill -9: no shutdown hook, no transaction ended, no file closed. */
    private static void dieIf(boolean now) {
        if (now) {
            Runtime.getRuntime().halt(KILLED);
        }
    }
}
