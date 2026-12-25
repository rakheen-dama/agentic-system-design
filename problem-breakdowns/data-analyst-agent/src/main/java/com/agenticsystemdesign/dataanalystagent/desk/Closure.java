package com.agenticsystemdesign.dataanalystagent.desk;

import java.time.LocalDate;

/** @param to the last closed day */
public record Closure(Cinema cinema, LocalDate from, LocalDate to, String reason) { }
