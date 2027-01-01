package com.agenticsystemdesign.deepresearchagent;

import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.Resource;

/** The frozen web: in production a search provider and a fetcher stand here. */
@Configuration(proxyBeanMethods = false)
class WebConfig {

    @Bean
    FrozenWeb frozenWeb(@Value("${web.pages}") Resource[] files, @Value("${web.not-there}") Set<String> notThere) {
        List<Page> pages = Stream.of(files).map(WebConfig::text).map(FrozenWeb::page).toList();
        return new FrozenWeb(pages, notThere);
    }

    private static String text(Resource file) {
        try {
            return file.getContentAsString(StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
