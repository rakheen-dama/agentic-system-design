package com.agenticsystemdesign.reflection.brief;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.stereotype.Component;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The briefs in {@code briefs.yaml}. The file also holds the lab's traps, which the loop has no way to see. */
@Component
public class Briefs {

    private static final YAMLMapper YAML = YAMLMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build();

    private final List<Brief> briefs = load("briefs.yaml", Brief[].class);

    public Optional<Brief> find(String id) {
        return briefs.stream().filter(b -> b.id().equals(id)).findFirst();
    }

    /** Reads a list from one of the module's YAML files. */
    public static <T> List<T> load(String file, Class<T[]> type) {
        try (InputStream in = Briefs.class.getResourceAsStream("/" + file)) {
            return Arrays.asList(YAML.readValue(in, type));
        } catch (IOException e) {
            throw new UncheckedIOException("can't read " + file, e);
        }
    }
}
