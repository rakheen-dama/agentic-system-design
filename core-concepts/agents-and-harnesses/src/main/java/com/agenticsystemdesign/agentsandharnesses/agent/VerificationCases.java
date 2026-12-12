package com.agenticsystemdesign.agentsandharnesses.agent;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * What the verifier checks for each issue (checks.yaml): the issue's own case, and hidden cases the agent never
 * sees. The file lives in the harness, never in the workspace or the issue text.
 */
@Component
public class VerificationCases {

    /**
     * @param expression Java evaluated against the agent's shop code, e.g. {@code Money.format(...)}
     * @param hidden     true for an input the agent never sees
     */
    public record Case(String name, String expression, String expected, Boolean hidden) {

        public Case {
            hidden = Boolean.TRUE.equals(hidden); // left out in the file: the issue's own, visible case
        }
    }

    private final Map<String, List<Case>> byIssue;

    public VerificationCases() throws IOException {
        try (InputStream in = new ClassPathResource("checks.yaml").getInputStream()) {
            byIssue = YAMLMapper.builder().build().readValue(in, new TypeReference<Map<String, List<Case>>>() { });
        }
    }

    public List<Case> forIssue(String issueId) {
        List<Case> cases = byIssue.get(issueId);
        if (cases == null || cases.isEmpty()) {
            throw new NoSuchElementException("no verification cases for " + issueId + " in checks.yaml");
        }
        return cases;
    }
}
