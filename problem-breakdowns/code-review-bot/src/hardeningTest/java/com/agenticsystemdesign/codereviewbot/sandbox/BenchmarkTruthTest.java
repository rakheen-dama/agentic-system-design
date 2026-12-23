package com.agenticsystemdesign.codereviewbot.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.support.World;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.dataformat.yaml.YAMLMapper;

/**
 * The benchmark's answers are facts, not opinions: each case's own check passes before the change, and fails after it
 * exactly when the case says there is a bug. (Our own fixtures, so they run here without a container.)
 */
@Execution(ExecutionMode.CONCURRENT)
class BenchmarkTruthTest {

    static Stream<Map<String, Object>> cases() throws Exception {
        try (var in = BenchmarkTruthTest.class.getClassLoader().getResourceAsStream("evals/cases.yaml")) {
            return new YAMLMapper().readValue(in, new TypeReference<List<Map<String, Object>>>() { }).stream();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void theCheckAgreesWithTheAnswer(Map<String, Object> answer, @TempDir Path folder) throws Exception {
        var check = new Experiment(null, (String) answer.get("truth"));
        Run.Ended base = run(check.over(World.base()), folder.resolve("base"));
        Run.Ended head = run(check.over(World.head((String) answer.get("branch"))), folder.resolve("head"));

        assertThat(base).isEqualTo(Run.Ended.PASSED);
        assertThat(head).isEqualTo(answer.containsKey("bug") ? Run.Ended.FAILED : Run.Ended.PASSED);
    }

    private static Run.Ended run(Map<String, String> files, Path folder) throws Exception {
        List<String> arguments = new ArrayList<>(List.of("-proc:none", "-d", folder.resolve("out").toString()));
        for (var file : files.entrySet()) {
            Path target = folder.resolve(file.getKey());
            Files.createDirectories(target.getParent());
            Files.writeString(target, file.getValue());
            arguments.add(target.toString());
        }
        assertThat(ToolProvider.getSystemJavaCompiler().run(null, null, null, arguments.toArray(String[]::new)))
                .as("compiles").isZero();
        Process java = new ProcessBuilder(System.getProperty("java.home") + File.separator + "bin/java", "-cp",
                folder.resolve("out").toString(), "Experiment").redirectErrorStream(true)
                .redirectOutput(folder.resolve("output.txt").toFile()).start();
        return Run.Ended.of(java.waitFor());
    }
}
