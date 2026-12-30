package com.agenticsystemdesign.codeexecution.shop;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;

/**
 * One box, as the van company's app has it. In JSON it reads as the tool's description says.
 *
 * @param week        of the month, 1 to 4
 * @param minutesLate below zero if it came early, null if it never came
 * @param late        by a minute or more; a box that never came isn't late
 */
public record Delivery(int id, LocalDate day, String round, String customer, int week, String due,
                       @JsonProperty("minutes_late") Integer minutesLate, boolean late) { }
