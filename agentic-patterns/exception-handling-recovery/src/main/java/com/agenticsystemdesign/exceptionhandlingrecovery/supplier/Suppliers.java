package com.agenticsystemdesign.exceptionhandlingrecovery.supplier;

import com.agenticsystemdesign.exceptionhandlingrecovery.booking.Answer;
import java.time.LocalDate;

/** The outside world: companies that book and cancel under a key we choose. */
public interface Suppliers {

    /** @throws NoAnswerException if nothing came back. It may be booked all the same */
    Answer book(String key, String supplier, LocalDate day, int people);

    /** @throws NoAnswerException if nothing came back. It may be cancelled all the same */
    Answer cancel(String key, String supplier);
}
