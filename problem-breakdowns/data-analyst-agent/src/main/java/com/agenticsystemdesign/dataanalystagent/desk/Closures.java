package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.read.Reading;
import java.util.List;

/** When cinemas were closed. Everybody may know that, and every answer that it touches says so. */
public record Closures(List<Closure> all) {

    /** Those of the cinemas that a reading adds up, in its days. */
    public List<Closure> in(Reading reading) {
        List<String> summed = reading.place().cinemas().stream().map(Cinema::name).toList();
        return all.stream().filter(closure -> summed.contains(closure.cinema())
                && closure.days().overlap(reading.period()).isPresent()).toList();
    }
}
