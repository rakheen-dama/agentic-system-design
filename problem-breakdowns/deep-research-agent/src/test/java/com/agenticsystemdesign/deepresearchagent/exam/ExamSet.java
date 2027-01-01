package com.agenticsystemdesign.deepresearchagent.exam;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * What can be sat: the exam, the questions of the videos, and one question to try a model with.
 *
 * @param files where its webs and keys stand
 */
record ExamSet(String name, List<ExamQuestion> questions, List<Decision> decisions, List<Path> files) {

    static final String EXAM = "exam";

    /** @param module this module's folder */
    static ExamSet of(String name, Path module) throws IOException {
        List<Path> files = files(name, module);
        return switch (name) {
            case EXAM -> authors(files);
            case "filmed" -> new ExamSet(name, Stream.concat(StreetLightsKey.fourWordings("S2").stream(),
                    StreetLightsKey.fourWordings("C3").stream()).toList(),
                    IntStream.range(0, 4).mapToObj(StreetLightsKey::decision).toList(), files);
            case "trial" -> new ExamSet(name, List.of(StreetLightsKey.question("S1", 0)), List.of(StreetLightsKey.decision(0)),
                    files);
            default -> throw new IllegalArgumentException("EXAM is exam, filmed or trial, not " + name);
        };
    }

    static List<Path> files(String name, Path module) {
        Path resources = module.resolve("src/test/resources");
        return name.equals(EXAM) ? List.of(resources.resolve("exam/web-1.json"), resources.resolve("exam/web-2.json"))
                : List.of(resources.resolve(StreetLightsKey.FILE));
    }

    /** What somebody has to decide about the authors' files before the exam starts; nothing, as long as they aren't there. */
    static List<String> warnings(Path module) throws IOException {
        List<String> all = new ArrayList<>();
        for (Path file : files(EXAM, module)) {
            if (Files.exists(file)) {
                AuthorsWeb.read(file.getFileName().toString(), Files.readString(file)).warnings()
                        .forEach(one -> all.add(file.getFileName() + ", " + one));
            }
        }
        return all;
    }

    /** The questions that everybody in the results has an answer to, if they are asked in parts. {@link #hash} stays the whole set's. */
    ExamSet reached(ResultsFile file) {
        return !file.setup().sitting().inParts() ? this : new ExamSet(name, questions.stream().filter(question -> !file.asked().isEmpty()
                && file.asked().stream().allMatch(who -> file.has(question.id(), who))).toList(), decisions, files);
    }

    String hash() throws IOException {
        return Setup.hashOf(files);
    }

    /** Two authors who don't know of each other. Each file is read whole before anybody is asked. */
    private static ExamSet authors(List<Path> files) throws IOException {
        List<ExamQuestion> questions = new ArrayList<>();
        List<Decision> decisions = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            AuthorsWeb web = AuthorsWeb.read("" + (i + 1), Files.readString(files.get(i)));
            questions.addAll(web.questions());
            decisions.addAll(web.decisions());
        }
        return new ExamSet(EXAM, questions, decisions, files);
    }
}
