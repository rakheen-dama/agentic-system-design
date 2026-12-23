package com.agenticsystemdesign.codereviewbot.graph;

import com.agenticsystemdesign.codereviewbot.graph.FileFacts.Declaration;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * What a pull request changes in the graph: new facts for some files, laid over the base revision's, which stay as they
 * are for every other pull request.
 *
 * <p>Guarantee: base plus overlay is what a full index of the head revision would say. An unedited file can still mean
 * something new, so the files to index again are:
 * <ul>
 *   <li>those the pull request edited or added;</li>
 *   <li>those whose facts were worked out from a file it edited or deleted;</li>
 *   <li>those that write the name of a type it adds: that name may now mean the new type.</li>
 * </ul>
 *
 * @param facts    the new facts, by path
 * @param replaced every path whose base facts no longer count (indexed again, or deleted)
 */
public record PullRequestOverlay(Map<String, FileFacts> facts, Set<String> replaced) {

    public static PullRequestOverlay of(JavaIndexer indexer, Map<String, FileFacts> base,
                                        Map<String, String> baseSources, Map<String, String> headSources) {
        Set<String> touched = new TreeSet<>();
        baseSources.forEach((path, text) -> {
            if (!Objects.equals(text, headSources.get(path))) {
                touched.add(path);
            }
        });
        headSources.keySet().stream().filter(path -> !baseSources.containsKey(path)).forEach(touched::add);

        Set<String> edited = touched.stream().filter(headSources::containsKey)
                .collect(Collectors.toCollection(TreeSet::new));
        Map<String, FileFacts> editedFacts = indexer.index(headSources, edited);
        if (hasHiddenTypes(base) || hasHiddenTypes(editedFacts)) {
            return new PullRequestOverlay(indexer.index(headSources), union(baseSources.keySet(),
                    headSources.keySet()));
        }

        // by full name: a Foo that moves to another package is a new Foo to whoever writes that name
        Set<String> known = types(only(base, touched)).map(Declaration::symbol).collect(Collectors.toSet());
        Set<String> newTypes = types(editedFacts).filter(t -> !known.contains(t.symbol())).map(Declaration::name)
                .collect(Collectors.toSet());
        Set<String> affected = base.values().stream()
                .filter(f -> !touched.contains(f.path()))
                .filter(f -> f.dependsOn().stream().anyMatch(touched::contains)
                        || f.identifiers().stream().anyMatch(newTypes::contains))
                .map(FileFacts::path).collect(Collectors.toCollection(TreeSet::new));

        Map<String, FileFacts> facts = new TreeMap<>(editedFacts);
        facts.putAll(indexer.index(headSources, affected));
        return new PullRequestOverlay(facts, union(touched, affected));
    }

    /** The head revision's graph. */
    public Map<String, FileFacts> over(Map<String, FileFacts> base) {
        Map<String, FileFacts> head = new TreeMap<>(base);
        head.keySet().removeAll(replaced);
        head.putAll(facts);
        return head;
    }

    /** A top-level type that isn't named after its file can't be found from outside it: then index everything. */
    private static boolean hasHiddenTypes(Map<String, FileFacts> facts) {
        return facts.values().stream().anyMatch(f -> f.declarations().stream()
                .filter(PullRequestOverlay::isType).map(Declaration::symbol)
                .anyMatch(s -> !s.contains("$") && !s.equals(RepositoryFiles.typeOf(f.path()))));
    }

    private static Stream<Declaration> types(Map<String, FileFacts> facts) {
        return facts.values().stream().flatMap(f -> f.declarations().stream()).filter(PullRequestOverlay::isType);
    }

    private static boolean isType(Declaration d) {
        return switch (d.kind()) {
            case "CLASS", "INTERFACE", "ENUM", "RECORD", "ANNOTATION_TYPE" -> true;
            default -> false;
        };
    }

    private static Map<String, FileFacts> only(Map<String, FileFacts> facts, Set<String> paths) {
        Map<String, FileFacts> kept = new TreeMap<>(facts);
        kept.keySet().retainAll(paths);
        return kept;
    }

    private static Set<String> union(Set<String> a, Set<String> b) {
        Set<String> all = new TreeSet<>(a);
        all.addAll(b);
        return all;
    }
}
