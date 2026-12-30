package com.agenticsystemdesign.codeexecution.shop;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;

/** The van company's app: the 400 deliveries of March 2027, in the order of the stops. It knows no other month. */
public final class VanApp {

    private static final LocalDate FIRST = LocalDate.of(2027, 3, 1);
    private static final LocalDate LAST = LocalDate.of(2027, 3, 31);

    private final List<Delivery> deliveries;

    public VanApp(String resource) {
        deliveries = CsvFile.read(resource, 6, VanApp::delivery);
    }

    /** An empty list would read like a quiet month, so days that the app knows nothing about are refused. */
    public List<Delivery> between(LocalDate first, LocalDate last) {
        if (first.isBefore(FIRST) || last.isAfter(LAST)) {
            throw new Refusal("the van's app has March 2027 only, from " + FIRST + " to " + LAST);
        }
        if (last.isBefore(first)) {
            throw new Refusal("last_day is before first_day");
        }
        return deliveries.stream().filter(d -> !d.day().isBefore(first) && !d.day().isAfter(last)).toList();
    }

    public List<Delivery> all() {
        return deliveries;
    }

    private static Delivery delivery(String[] row) {
        LocalDate day = LocalDate.parse(row[1]);
        Integer late = row[5].isEmpty() ? null
                : (int) Duration.between(LocalTime.parse(row[4]), LocalTime.parse(row[5])).toMinutes();
        return new Delivery(Integer.parseInt(row[0]), day, row[2], row[3], (day.getDayOfMonth() - 2) / 7 + 1, row[4],
                late, late != null && late > 0);
    }
}
