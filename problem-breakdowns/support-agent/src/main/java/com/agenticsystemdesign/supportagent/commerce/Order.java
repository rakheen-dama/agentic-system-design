package com.agenticsystemdesign.supportagent.commerce;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** An order as the retailer's commerce system owns it: lines with what was paid and refunded, and carrier events. */
public record Order(String orderId, String customerId, String region, Instant placedAt, Instant deliveredAt,
                    String promoCode, List<Line> lines, List<CarrierEvent> carrierEvents) {

    public Order {
        lines = List.copyOf(lines);
        carrierEvents = List.copyOf(carrierEvents);
    }

    public Optional<Line> line(String itemId) {
        return lines.stream().filter(l -> l.itemId().equals(itemId)).findFirst();
    }

    /**
     * @param listingDescription what the product page said (the judge compares evidence with it)
     * @param paidUsd            what the customer paid for this line (after any promotion)
     * @param refundedUsd        refunded so far; commerce keeps it at or below {@code paidUsd}
     */
    public record Line(String itemId, String sku, String name, String category, String listingDescription,
                       BigDecimal listPriceUsd, BigDecimal paidUsd, BigDecimal refundedUsd) {

        public BigDecimal refundableUsd() {
            return paidUsd.subtract(refundedUsd);
        }
    }

    public record CarrierEvent(Instant at, String code, String note) { }
}
