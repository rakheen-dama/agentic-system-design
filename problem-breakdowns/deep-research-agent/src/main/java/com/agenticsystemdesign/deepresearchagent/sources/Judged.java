package com.agenticsystemdesign.deepresearchagent.sources;

import java.util.Optional;

/** An answer with its standing, and the page that is the reason for it, if one is. */
public record Judged(Reading reading, Standing standing, Optional<Reading> because) { }
