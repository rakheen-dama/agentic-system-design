package com.agenticsystemdesign.dataanalystagent.desk;

import com.agenticsystemdesign.dataanalystagent.read.Meaning;
import java.util.List;

/** When cinemas were closed. Everybody may know that, and every answer that it touches says so. */
public record Closures(List<Closure> all) {

    /** Those of the cinemas that are added up, in its days. */
    public List<Closure> in(Meaning meaning) {
        List<String> summed = meaning.place().cinemas().stream().map(Cinema::name).toList();
        return all.stream().filter(closure -> summed.contains(closure.cinema())
                && closure.days().overlap(meaning.period()).isPresent()).toList();
    }
}
