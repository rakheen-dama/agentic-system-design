package com.agenticsystemdesign.exceptionhandlingrecovery.booking;

/** How a plan ended. Every ending but {@code COMPLETE} undoes everything that was booked. */
public enum Ending { COMPLETE, NOTHING_SUITS, CALLED_OFF, ASSISTANT_UNAVAILABLE }
