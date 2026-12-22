package com.agenticsystemdesign.a2a.desk.partner;

import java.time.Duration;
import org.a2aproject.sdk.spec.Message;

/** One partner, for the length of one order. Every call comes back within a limit, with exactly one {@link Reply}. */
public interface Partner {

    /** The name we know it by, from our own list. */
    String name();

    /** Whether its card promises that the same message id never opens a second task. The protocol doesn't. */
    boolean recognisesRepeats();

    /** Sends the order and follows its task until something in {@link Reply} is true. */
    Reply send(Message order);

    /** Follows a task from where it is now. */
    Reply subscribe(String taskId);

    Reply get(String taskId);

    Reply cancel(String taskId);

    /** What is left of the order's time; zero or less when it is up. */
    Duration timeLeft();
}
