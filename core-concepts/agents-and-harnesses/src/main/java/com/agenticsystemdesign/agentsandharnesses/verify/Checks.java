package com.agenticsystemdesign.agentsandharnesses.verify;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * What the verifier checks for each issue (classpath {@code checks.yaml}): the issue's own case and hidden cases the
 * agent never sees. The file belongs to the harness: it is never in the workspace, the issue text or a prompt.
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

    private final Map<String, List<Check>> byIssue;

    public Checks() {
        try (InputStream in = new ClassPathResource("checks.yaml").getInputStream()) {
            byIssue = Map.copyOf(YAMLMapper.builder().build()
                    .readValue(in, new TypeReference<Map<String, List<Check>>>() { }));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
