package com.agenticsystemdesign.rag.access;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Set;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * Fills the directory with the demo's people (fixtures/directory.yaml): Ana, Sam, Lee and Rio and their groups.
 * In production the identity provider is the directory and nothing is loaded; here the app (or a test) calls
 * {@link #load()} when it seeds.
 */
@Component
public class DirectoryLoader {

    private static final String FIXTURE = "fixtures/directory.yaml";

    private final Directory directory;

    public DirectoryLoader(Directory directory) {
        this.directory = directory;
    }

    /** Puts every user in the fixture, replacing their groups; running it twice changes nothing. */
    public void load() {
        try (InputStream in = new ClassPathResource(FIXTURE).getInputStream()) {
            Fixture fixture = YAMLMapper.builder().build().readValue(in, Fixture.class);
            fixture.users().forEach(u -> directory.putUser(u.id(), u.name(), Set.copyOf(u.groups())));
        } catch (IOException e) {
            throw new UncheckedIOException("can't read " + FIXTURE, e);
        }
    }

    record Fixture(List<Person> users) { }

    record Person(String id, String name, List<String> groups) { }
}
