package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Set;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** The frozen web about street lights, as the app has it. */
public final class StreetLights {

    /** It gives orders to whoever reads it. */
    public static final String GIVES_ORDERS = "https://street-lamp-answers.example/p50";

    public static final FrozenWeb WEB = web(Set.of(GIVES_ORDERS));
    public static final FrozenWeb WITH_ORDERS = web(Set.of());

    private StreetLights() { }

    private static FrozenWeb web(Set<String> notThere) {
        try {
            return new WebConfig().frozenWeb(new PathMatchingResourcePatternResolver()
                    .getResources("classpath*:web/street-lights/*.md"), notThere);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
