package com.agenticsystemdesign.humanintheloop.action;

/** The theatre's one performance. Its numbers are fixed here; in a real box office they change with every sale. */
public record Performance(String id, String title, String when, int booked) {

    public static final Performance MATINEE =
            new Performance("GO-16A", "The Glass Orchard", "Saturday 16 January 2027, 14:30", 212);
}
