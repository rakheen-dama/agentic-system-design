package com.agenticsystemdesign.promptchaining.exhibit;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.List;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** {@code museum.yaml}, as it is written. */
record MuseumFile(List<Maker> makers, List<Exhibit> exhibits) {

    static MuseumFile read() {
        try (InputStream in = MuseumFile.class.getResourceAsStream("/museum.yaml")) {
            return YAMLMapper.builder().build().readValue(in, MuseumFile.class);
        } catch (IOException e) {
            throw new UncheckedIOException("can't read museum.yaml", e);
        }
    }
}
