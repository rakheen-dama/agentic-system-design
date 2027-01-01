package com.agenticsystemdesign.deepresearchagent.exam;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** The saved results of every model print the tables that stand beside them, letter for letter. */
class SavedTablesTest {

    @ParameterizedTest
    @CsvSource({"exam, 2", "exam/filmed, 2", "exam/sonnet, 1"})
    void whatWasPrintedIsPrintedAgain(String place, int models) throws IOException {
        Path folder = Path.of(place);
        Assumptions.assumeTrue(Files.exists(folder), "started outside this module's folder");
        List<ResultsFile> files = ExamTable.results(folder);
        assertThat(files).hasSizeGreaterThanOrEqualTo(models);
        for (ResultsFile file : files) {
            String name = file.setup().set() + "-" + file.setup().model().replaceFirst(" .*", "").replace(':', '-') + "-table.txt";
            assertThat(String.join("\n", ExamTable.print(ExamTable.setOf(file, Path.of("").toAbsolutePath()), file, folder)).strip())
                    .as(name).isEqualTo(Files.readString(folder.resolve(name)).strip());
        }
    }
}
