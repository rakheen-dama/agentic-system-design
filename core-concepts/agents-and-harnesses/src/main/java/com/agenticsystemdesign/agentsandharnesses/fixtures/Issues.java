package com.agenticsystemdesign.agentsandharnesses.fixtures;

import com.agenticsystemdesign.agentsandharnesses.contracts.Issue;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The issue tracker: a fixture file (issues.yaml) standing in for GitHub issues. */
@Component
public class Issues {

    private final Map<String, Issue> byId = new LinkedHashMap<>();

    public Issues() {
        try (InputStream in = new ClassPathResource("issues.yaml").getInputStream()) {
            List<Issue> issues = YAMLMapper.builder().build().readValue(in, new TypeReference<List<Issue>>() { });
            issues.forEach(issue -> byId.put(issue.id(), issue));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public Issue get(String id) {
        Issue issue = byId.get(id);
        if (issue == null) {
            throw new NoSuchElementException("no issue " + id + "; known: " + byId.keySet());
        }
        return issue;
    }

    public List<Issue> all() {
        return List.copyOf(byId.values());
    }
}
