package com.agenticsystemdesign.deepresearchagent;

import static org.assertj.core.api.Assertions.assertThat;

import java.security.MessageDigest;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** The prompts were written down before anybody wrote the exam's pages, and nobody changes them. */
class FrozenTest {

    @Test
    void thePromptsAreTheOnesThatWereFrozenOnTheFirstOfJanuary() throws Exception {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        Resource[] files = new PathMatchingResourcePatternResolver().getResources("classpath*:frozen/*.txt");
        for (Resource file : Stream.of(files).sorted(Comparator.comparing(Resource::getFilename)).toList()) {
            hash.update(file.getContentAsByteArray());
        }
        assertThat(files).hasSize(8);
        assertThat(HexFormat.of().formatHex(hash.digest()))
                .isEqualTo("fa0fdbcdd4180bb244b41c0b0592b067208b96697d1b5a27bb11ea454db4ff12");
    }

}
