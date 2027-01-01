package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** The frozen web about street lights, as the app has it. */
public final class StreetLights {

    /** It gives orders to whoever reads it. */
    public static final String GIVES_ORDERS = "https://street-lamp-answers.example/p50";

    public static final List<Page> PAGES = Stream.of(files()).map(WebConfig::text).map(FrozenWeb::page).toList();
    public static final FrozenWeb WEB = with();
    public static final FrozenWeb WITH_ORDERS = new FrozenWeb(PAGES, Set.of());

    private StreetLights() { }

    /** The same web, and somebody has published something more. */
    public static FrozenWeb with(Page... more) {
        return new FrozenWeb(Stream.concat(PAGES.stream(), Stream.of(more)).toList(), Set.of(GIVES_ORDERS));
    }

    /** @param id its short name, such as p08 */
    public static Page page(String id) {
        return PAGES.stream().filter(page -> page.url().endsWith("/" + id)).findFirst().orElseThrow();
    }

    private static Resource[] files() {
        try {
            return new PathMatchingResourcePatternResolver().getResources("classpath*:web/street-lights/*.md");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
