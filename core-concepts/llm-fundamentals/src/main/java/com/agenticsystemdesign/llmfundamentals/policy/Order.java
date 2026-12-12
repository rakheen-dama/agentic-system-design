package com.agenticsystemdesign.llmfundamentals.policy;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

public record Order(String id, String category, LocalDate orderDate, LocalDate deliveredDate, boolean finalSale,
                    double amount) {

    /**
     * The facts the model gets about the order. The day count is worked out here: date arithmetic is a job
     * for code, not for a 4B model.
     */
    public String facts(LocalDate today) {
        long days = ChronoUnit.DAYS.between(deliveredDate, today);
        return "Order %s: category %s, amount %.2f, ordered %s, delivered %s (%d days before today, %s), final sale: %s."
                .formatted(id, category, amount, orderDate, deliveredDate, days, today, finalSale ? "yes" : "no");
    }
}
