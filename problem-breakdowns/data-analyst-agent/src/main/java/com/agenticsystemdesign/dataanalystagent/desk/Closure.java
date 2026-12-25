package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.read.Period;

/** @param days from the first closed day to the last */
public record Closure(String cinema, Period days, String reason) { }
