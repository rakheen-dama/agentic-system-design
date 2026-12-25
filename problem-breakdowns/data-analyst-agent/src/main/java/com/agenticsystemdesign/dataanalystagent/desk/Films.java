package com.agenticsystemdesign.dataanalystagent.desk;

import java.util.List;

/** The titles a question can name, in the order in which the films opened. */
public record Films(List<String> titles) {

    public Films {
        titles = List.copyOf(titles);
    }
}
