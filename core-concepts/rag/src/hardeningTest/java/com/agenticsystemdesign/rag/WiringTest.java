package com.agenticsystemdesign.rag;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.rag.embed.Embedder;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The app starts on the scripted model, the schema migrates, and both search extensions are installed. */
@RagTest
class WiringTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    Embedder embedder;

    @Test
    void theAppStartsWithBothSearchExtensionsAndTheEmbedder() {
        assertThat(jdbc.sql("SELECT extname FROM pg_extension").query(String.class).list())
                .contains("vector", "pg_search");
        assertThat(embedder.embedQuery("roll back the ledger")).hasSize(384);
    }
}
