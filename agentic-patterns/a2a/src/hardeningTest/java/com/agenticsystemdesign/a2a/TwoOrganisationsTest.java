package com.agenticsystemdesign.a2a;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Two organisations share a documented JSON shape and no class: neither house's code knows the other's. */
class TwoOrganisationsTest {

    @Test
    void neitherHouseUsesAClassOfTheOther() throws Exception {
        for (String[] houses : new String[][] {{"desk", "caterer"}, {"caterer", "desk"}}) {
            String other = "com/agenticsystemdesign/a2a/" + houses[1] + "/";
            List<Path> classes = classesOf(houses[0]);
            assertThat(classes).hasSizeGreaterThan(5);
            for (Path file : classes) {
                for (var entry : ClassFile.of().parse(file).constantPool()) {
                    if (entry instanceof ClassEntry used) {
                        assertThat(used.asInternalName()).as("used by " + file.getFileName()).doesNotContain(other);
                    }
                }
            }
        }
    }

    private static List<Path> classesOf(String house) throws IOException, URISyntaxException {
        Path app = Path.of(A2aApplication.class.getResource("A2aApplication.class").toURI()).getParent();
        try (Stream<Path> files = Files.walk(app.resolve(house))) {
            return files.filter(file -> file.toString().endsWith(".class"))
                    .filter(file -> !file.getFileName().toString().contains("Test")).toList();
        }
    }
}
