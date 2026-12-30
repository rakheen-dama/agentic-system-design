package com.agenticsystemdesign.codeexecution.shop;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Function;

/** One system's rows. Only the last column can hold a comma, so nothing in the file is quoted. */
final class CsvFile {

    private CsvFile() { }

    static <T> List<T> read(String resource, int columns, Function<String[], T> row) {
        try (InputStream in = CsvFile.class.getResourceAsStream(resource)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).lines().skip(1)
                    .map(line -> row.apply(line.split(",", columns))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
