package com.agenticsystemdesign.routing.centre;

import java.time.LocalDate;

public record Payment(String member, LocalDate date, String what, int pounds) { }
