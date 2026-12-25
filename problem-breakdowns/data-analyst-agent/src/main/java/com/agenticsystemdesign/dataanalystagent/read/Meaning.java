package com.agenticsystemdesign.dataanalystagent.read;

import com.agenticsystemdesign.dataanalystagent.catalogue.Figure;
import java.util.Optional;

/** What would be added up. Anybody may make one, and nothing official accepts it: that takes a {@link Reading}. */
public record Meaning(Figure figure, Place place, Optional<String> film, Split split, Period period) { }
