package com.agenticsystemdesign.rag.source;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Seeds the wiki with the corpus in {@code classpath:corpus/*.md}: YAML front matter (id, title, kind, groups,
 * contextualize), then the Markdown body. Each document goes in at revision 1 if the wiki doesn't hold it yet, so
 * loading twice changes nothing. It is a bulk import, so it sends no webhooks: whoever seeds runs a sweep after.
 */
@Component
public class CorpusLoader {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private final JdbcSourceWiki wiki;

    public CorpusLoader(JdbcSourceWiki wiki) {
        this.wiki = wiki;
    }

    /** @return how many documents were inserted */
    public int load() {
        return load(id -> true);
    }

    /** Loads only the documents whose id passes {@code which} (tests seed what they need). */
    public int load(Predicate<String> which) {
        return (int) corpus().stream().filter(d -> which.test(d.docId())).filter(wiki::insertIfAbsent).count();
    }

    /** Every corpus document, parsed, at revision 1. */
    public static List<SourceDocument> corpus() {
        try {
            List<SourceDocument> docs = new ArrayList<>();
            for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath:corpus/*.md")) {
                docs.add(parse(r.getContentAsString(StandardCharsets.UTF_8)));
            }
            return docs;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static SourceDocument read(String docId) {
        return corpus().stream().filter(d -> d.docId().equals(docId)).findFirst().orElseThrow();
    }

    static SourceDocument parse(String file) {
        String text = file.replace("\r\n", "\n");
        if (!text.startsWith("---\n")) {
            throw new IllegalArgumentException("corpus file has no front matter");
        }
        int end = text.indexOf("\n---\n", 4);
        FrontMatter m = YAML.readValue(text.substring(4, end), FrontMatter.class);
        String body = text.substring(end + 5).strip() + "\n";
        return new SourceDocument(m.id(), 1, m.title(), m.kind(), Set.copyOf(m.groups()), m.contextualize(), body,
                false);
    }

    record FrontMatter(String id, String title, String kind, List<String> groups, boolean contextualize) { }
}
