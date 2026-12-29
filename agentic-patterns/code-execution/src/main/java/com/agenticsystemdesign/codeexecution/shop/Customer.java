package com.agenticsystemdesign.codeexecution.shop;

import java.time.LocalDate;

/**
 * One customer, as Ines's book has them.
 *
 * @param box  small, medium or large
 * @param note whatever Ines wrote there, such as an allergy
 */
public record Customer(String id, String name, String village, String box, LocalDate since, String note) { }
