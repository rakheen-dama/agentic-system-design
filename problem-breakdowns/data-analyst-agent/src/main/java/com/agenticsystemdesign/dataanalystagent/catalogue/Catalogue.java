package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** The agreed figures, and the words around them. */
public interface Catalogue {

    List<Figure> figures();

    /** @throws IllegalArgumentException if there is none of this name */
    Figure figure(String name);

    /** Words the business doesn't agree on, with the figures that each can mean. */
    Map<String, List<String>> unclear();

    /** Words that change nothing about a question. */
    Set<String> harmless();
}
