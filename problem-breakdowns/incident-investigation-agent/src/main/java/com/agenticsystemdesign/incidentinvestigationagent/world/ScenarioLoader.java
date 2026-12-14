package com.agenticsystemdesign.incidentinvestigationagent.world;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** Reads the scenarios in {@code classpath:world/incidents/*.yaml}, by id (the file name). */
public final class ScenarioLoader {

    private static final YAMLMapper YAML = YAMLMapper.builder().build();
    private static final String PATTERN = "classpath:world/incidents/*.yaml";

    private final Map<String, Scenario> cache = new ConcurrentHashMap<>();

    public Scenario load(String id) {
        return cache.computeIfAbsent(id, k -> {
            var resource = new PathMatchingResourcePatternResolver().getResource("classpath:world/incidents/"
                    + k + ".yaml");
            if (!resource.exists()) {
                throw new IllegalArgumentException("No scenario '" + k + "'; known: " + ids());
            }
            try (InputStream in = resource.getInputStream()) {
                Scenario s = YAML.readValue(in, Scenario.class);
                if (!k.equals(s.id())) {
                    throw new IllegalStateException("Scenario file " + k + ".yaml has id " + s.id());
                }
                if (s.alert().metric() == null || s.alert().metric().isBlank()) {
                    throw new IllegalStateException("Scenario " + k + "'s alert names no metric");
                }
                return s;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    public List<String> ids() {
        try {
            Resource[] files = new PathMatchingResourcePatternResolver().getResources(PATTERN);
            return Arrays.stream(files).map(Resource::getFilename).filter(n -> n != null && n.endsWith(".yaml"))
                    .map(n -> n.substring(0, n.length() - ".yaml".length())).sorted().toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
