package com.agenticsystemdesign.personalassistant.evals;

import com.agenticsystemdesign.personalassistant.evals.BenchmarkCase.Source;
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
 * The benchmark's cases: the authored ones ({@code evals/cases.yaml}) and every case a reviewer promoted from a
 * confirmed thumbs-down ({@code benchmark_cases}, source FEEDBACK). A promoted case stays: a failure users found once
 * is checked on every later version.
 */
@Component
public class BenchmarkCatalog {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();

    private record File(List<BenchmarkCase> cases) { }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    BenchmarkCatalog(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public List<BenchmarkCase> all() {
        List<BenchmarkCase> all = new ArrayList<>(seeds());
        jdbc.sql("select case_id, body::text from benchmark_cases where source = 'FEEDBACK' order by created_at")
                .query((rs, n) -> json.readValue(rs.getString(2), BenchmarkCase.class)
                        .as(rs.getString(1), Source.FEEDBACK))
                .list().forEach(all::add);
        return List.copyOf(all);
    }

    public List<BenchmarkCase> seeds() {
        try (InputStream in = new ClassPathResource("evals/cases.yaml").getInputStream()) {
            return YAML.readValue(in, File.class).cases().stream().map(c -> c.as(c.id(), Source.SEED)).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
