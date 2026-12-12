package com.agenticsystemdesign.agentsandharnesses.web;

import com.agenticsystemdesign.agentsandharnesses.AgentProperties;
import com.agenticsystemdesign.agentsandharnesses.sandbox.Sandbox;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Runs a probe program in the same sandbox the tests use, to show what it stops: "escape" tries to write outside
 * the workspace, reach the network and read host secrets; "spin" never ends, to show the timeout.
 */
@RestController
public class SandboxController {

    private final Sandbox sandbox;
    private final Path root;

    public SandboxController(Sandbox sandbox, AgentProperties props) {
        this.sandbox = sandbox;
        this.root = Path.of(props.workspace().root()).toAbsolutePath().normalize();
    }

    @PostMapping("/sandbox/probe")
    public Sandbox.Result probe(@RequestParam(defaultValue = "escape") String mode) throws IOException {
        Path dir = Files.createDirectories(root.resolve("probe"));
        try (InputStream in = new ClassPathResource("sandbox-probe/Probe.java").getInputStream()) {
            Files.write(dir.resolve("Probe.java"), in.readAllBytes());
        }
        String m = "spin".equals(mode) ? "spin" : "escape";
        return sandbox.run(dir, List.of("java", "-XX:-UsePerfData", "Probe.java", m),
                "spin".equals(m) ? Duration.ofSeconds(12) : Duration.ofSeconds(60), "probe", null);
    }
}
