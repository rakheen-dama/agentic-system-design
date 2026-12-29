package com.agenticsystemdesign.codeexecution;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codeexecution.gateway.GatewayConfig;
import com.agenticsystemdesign.codeexecution.gateway.ScriptedModel;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

/** The app as it starts, with a real Docker: what a viewer or the model writes runs in our sandbox, and nowhere else. */
@Tag("live")
@Timeout(60)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "agent.model.provider=scripted")
class AppContainerTest {

    @LocalServerPort
    private int port;
    @Autowired
    private GatewayConfig.Models models;

    @Test
    void everyProgramThatSomebodyWroteRunsInOurSandbox() throws Exception {
        String whoAmI;
        try (InputStream in = AppContainerTest.class.getResourceAsStream("/escapes/whoami.py")) {
            whoAmI = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        String program = whoAmI + "\nprint(len(list_deliveries('2027-03-02', '2027-03-05')))";
        for (int i = 0; i < 2; i++) { // the second time counts from the beginning
            assertThat(post("/programs", Map.of("program", program))).isEqualTo("""
                    Printed by the program, not checked:
                      | nobody with 0 special rights
                      | 100
                    Counted by us: it read 100 of March's 400 deliveries and 0 customers, in 1 call. Nothing was refused.
                    """);
        }
        ((ScriptedModel) models.apply(1)).enqueueReply("```python\n" + program + "\n```");
        assertThat(post("/questions", Map.of("question", "Who?", "version", "PROGRAM")))
                .contains("  | nobody with 0 special rights\n  | 100\n");
        assertThat(post("/escapes", Map.of("name", "WHOAMI", "container", "PLAIN"))).contains("  | root with 14 special rights\n");
        assertThat(post("/escapes", Map.of("name", "WHOAMI", "container", "OURS"))).contains("  | nobody with 0 special rights\n");
    }

    private String post(String path, Map<String, String> body) {
        return RestClient.create("http://127.0.0.1:" + port).post().uri(path).contentType(MediaType.APPLICATION_JSON).body(body)
                .retrieve().body(String.class);
    }
}
