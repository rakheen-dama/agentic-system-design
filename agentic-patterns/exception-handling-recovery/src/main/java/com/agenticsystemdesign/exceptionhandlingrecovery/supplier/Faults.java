package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer.Fate;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * The road between us and the suppliers, with the accidents that a demo step or a test orders. In memory: a crash of
 * the app clears them, as it clears the count of requests.
 */
@Component
@Primary
public class Faults implements Suppliers {

    public enum Operation { BOOK, CANCEL }

    public enum Kind {
        /** Nothing is done, and nothing comes back. */
        BUSY,
        /** It is done. Then, after {@code seconds}, nothing comes back. */
        LOSE_ANSWER,
        /** The request is on its way for {@code seconds}; then it is done and answered. */
        LATE,
        /** Cancellations only: what is booked stays booked. */
        REFUSE
    }

    /** @param times how many requests it hits */
    public record Fault(String supplier, Operation operation, Kind kind, int times, int seconds) {

        public Fault {
            Catalogue.supplier(supplier);
            if (operation == null || kind == null || times < 1 || seconds < 0
                    || kind == Kind.REFUSE && operation == Operation.BOOK) {
                throw new IllegalArgumentException("a fault needs a supplier, BOOK or CANCEL, a kind, times above 0 "
                        + "and seconds from 0; REFUSE is for CANCEL");
            }
        }
    }

    private final SupplierBook book;
    private final Map<String, Fault> armed = new HashMap<>();
    private final Map<String, Integer> requests = new HashMap<>();

    public Faults(SupplierBook book) {
        this.book = book;
    }

    /** Replaces the fault that this supplier's operation had. */
    public synchronized void arm(Fault fault) {
        armed.put(fault.supplier() + fault.operation(), fault);
    }

    public synchronized void clear() {
        armed.clear();
        requests.clear();
    }

    /** How many requests with this key have reached the supplier. */
    public synchronized int requests(Operation operation, String key) {
        return requests.getOrDefault(operation + key, 0);
    }

    @Override
    public Answer book(String key, String supplier, LocalDate day, int people) {
        return send(Operation.BOOK, key, supplier, () -> book.book(key, supplier, day, people));
    }

    @Override
    public Answer cancel(String key, String supplier) {
        return send(Operation.CANCEL, key, supplier, () -> book.cancel(key, supplier));
    }

    private Answer send(Operation operation, String key, String supplier,
                        java.util.function.Supplier<Answer> request) {
        Fault fault = next(supplier + operation);
        Kind kind = fault == null ? null : fault.kind();
        if (kind == Kind.LATE) {
            pause(fault);
        }
        arrived(operation + key);
        if (kind == Kind.BUSY) {
            throw new NoAnswerException(supplier);
        }
        // Only what is booked can be refused a cancellation. Any other key has to reach the book, which marks it.
        if (kind == Kind.REFUSE) {
            for (SupplierBook.Line line : book.standing()) {
                if (line.key().equals(key)) {
                    return new Answer(Fate.BOOKED, line.reference(), "we don't cancel within 14 days");
                }
            }
        }
        Answer answer = request.get();
        if (kind == Kind.LOSE_ANSWER) {
            pause(fault);
            throw new NoAnswerException(supplier);
        }
        return answer;
    }

    private synchronized Fault next(String where) {
        Fault fault = armed.get(where);
        if (fault != null) {
            armed.put(where, fault.times() == 1 ? null : new Fault(fault.supplier(), fault.operation(), fault.kind(),
                    fault.times() - 1, fault.seconds()));
        }
        return fault;
    }

    private synchronized void arrived(String request) {
        requests.merge(request, 1, Integer::sum);
    }

    private static void pause(Fault fault) {
        try {
            Thread.sleep(fault.seconds() * 1_000L);
        } catch (InterruptedException e) { // our own worker is going down: nobody is left to hear the answer
            Thread.currentThread().interrupt();
            throw new NoAnswerException(fault.supplier());
        }
    }
}
