package com.agenticsystemdesign.dataanalystagent.desk;

import java.util.List;

/** The cinemas a login may see, out of all of them. Read from {@code mart.access} under that login. */
public record Sight(List<Cinema> all, List<Cinema> seen) {

    public Sight {
        all = List.copyOf(all);
        seen = List.copyOf(seen);
    }
}
