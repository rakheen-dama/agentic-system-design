package com.agenticsystemdesign.supportagent.evals;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The suite: the authored scenarios (evals/scenarios.yaml) plus every rep correction an expert approved
 * ({@code scenario_drafts} with status APPROVED). A draft never runs until approved: an unhappy customer may have
 * received a correct denial.
 */
@Component
public class ScenarioCatalog {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private final JdbcClient jdbc;
    private final JsonMapper json;

    ScenarioCatalog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    record File(List<Scenario> scenarios) { }

    public List<Scenario> all() {
        List<Scenario> all = new ArrayList<>(authored());
        jdbc.sql("select scenario from scenario_drafts where status = 'APPROVED' order by created_at")
                .query(String.class).list()
                .forEach(text -> all.add(json.readValue(text, Scenario.class)));
        return List.copyOf(all);
    }

    public List<Scenario> authored() {
        try (InputStream in = new ClassPathResource("evals/scenarios.yaml").getInputStream()) {
            return YAML.readValue(in, File.class).scenarios().stream()
                    .map(s -> new Scenario(s.id(), s.split(), s.steps(), s.confirms(), s.expect(), "authored"))
                    .toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
