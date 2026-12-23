package com.agenticsystemdesign.codereviewbot.sandbox;

import com.agenticsystemdesign.codereviewbot.graph.JavaIndexer;
import com.agenticsystemdesign.codereviewbot.snapshot.ReviewScope;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * A small check the verifier wrote: import lines, then statements that throw if the code misbehaves. The harness puts
 * them in a class of its own, so the model writes no {@code main} and reports no result.
 */
public record Experiment(ReviewScope scope, String code) {

    private static final String FILE = "Experiment.java";

    /** The revision's main code with the check beside it. */
    Map<String, String> over(Map<String, String> revision) {
        Map<String, String> files = revision.entrySet().stream()
                .filter(f -> ("/" + f.getKey()).contains("/src/main/java/") && f.getKey().endsWith(".java"))
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, TreeMap::new));
        files.put(FILE, source());
        return files;
    }

    /** Whether the check refers to anything declared in one of {@code paths}: the compiler says, not the model. */
    public boolean uses(Map<String, String> revision, Set<String> paths) {
        return new JavaIndexer().index(over(revision), Set.of(FILE)).get(FILE).dependsOn().stream()
                .anyMatch(paths::contains);
    }

    private String source() {
        String imports = code.lines().filter(Experiment::isImport).collect(Collectors.joining("\n"));
        String body = code.lines().filter(line -> !isImport(line)).collect(Collectors.joining("\n"));
        return imports + """

                public class Experiment {
                    static void check() throws Throwable {
                %s
                    }

                    public static void main(String[] args) {
                        try {
                            check();
                        } catch (Throwable wrong) {
                            System.out.println(wrong);
                            System.exit(%d);
                        }
                        System.exit(%d);
                    }
                }
                """.formatted(body, Run.FAILED, Run.PASSED);
    }

    private static boolean isImport(String line) {
        return line.strip().startsWith("import ");
    }
}
