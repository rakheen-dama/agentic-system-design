package com.agenticsystemdesign.agentsandharnesses.verify;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * What the verifier checks for each issue (classpath {@code checks.yaml}): the issue's own case, hidden cases the
 * agent never sees, and the hidden regression cases every issue gets ({@value #EVERY_ISSUE}). These are the only
 * pass/fail gate. The file belongs to the harness: it is never in the workspace, the issue text or a prompt.
 */
@Component
public class Checks {

    /**
     * @param expression Java the probe evaluates against the agent's code, with fully qualified names
     * @param expected   the value the harness compares with; it never enters the sandbox
     * @param hidden     an input the agent never sees (left out in the file: the issue's own, visible case)
     */
    public record Check(String name, String expression, String expected, Boolean hidden) {

        public Check {
            hidden = Boolean.TRUE.equals(hidden);
        }
    }

    /** The key whose cases are added after every issue's own. */
    static final String EVERY_ISSUE = "every-issue";

    private final Map<String, List<Check>> byIssue;

    public Checks() {
        Map<String, List<Check>> file;
        try (InputStream in = new ClassPathResource("checks.yaml").getInputStream()) {
            file = YAMLMapper.builder().build().readValue(in, new TypeReference<Map<String, List<Check>>>() { });
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        List<Check> everyIssue = file.getOrDefault(EVERY_ISSUE, List.of());
        var issues = new HashMap<String, List<Check>>();
        file.forEach((issue, own) -> {
            if (!issue.equals(EVERY_ISSUE)) {
                issues.put(issue, Stream.concat(own.stream(), everyIssue.stream()).toList());
            }
        });
        byIssue = Map.copyOf(issues);
    }

    /** The most checks any issue has: what the verifier's worst case is sized by. */
    public int mostForOneIssue() {
        return byIssue.values().stream().mapToInt(List::size).max().orElse(0);
    }

    /** The issue's checks, or none if the harness has none for it (then nothing can be verified). */
    public List<Check> forIssue(String issueId) {
        return byIssue.getOrDefault(issueId, List.of());
    }
}
