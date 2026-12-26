package com.agenticsystemdesign.quarantinedreader;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** H1: the shortcuts that would let a letter's words or values in. Each is tried with a real compiler, and refused. */
class DoesNotCompileTest {

    private static final String BASE = "com.agenticsystemdesign.quarantinedreader.";

    /** Everything that such a shortcut could have at hand. */
    private static final String CLASS = """
            package %1$s%2$s;
            import %1$sdesk.*; import %1$splan.*; import %1$squarantine.*; import %1$sshop.*; import %1$srun.Run;
            class Shortcut { Object take(Run run, Letter letter, LetterAnswer answer, Planner planner, Reader reader,
                DairyFile file, Order order, Change change, Desk desk, Desk.Job job, Book book, Card card) throws Exception {
                %3$s } }""";

    /** Tried from the packages that have a letter in their hands, and from one that has nothing to do with it. */
    @ParameterizedTest
    @ValueSource(strings = {
            "return letter.text();",
            "return answer.words.shown();",
            "return new Letter(\"office@harrowmere.example\", \"text\").text();",
            "return planner.plan(run, letter, file);",
            "return planner.plan(run, answer.words, file);",
            "return new Step.Told(answer.change);",
            "return new Step.Ask(order, Field.Of.WHEELS, false);",
            "return new Step(null) { };",
            "return new LetterAnswer(change.field(), change, null, answer.words, false);",
            "return new DairyWords(\"words\", \"words\");",
            "return new Change.NewAccount(\"60-83-12 71904456\");",
            "return new Change() { public String order() { return \"214\"; } };",
            "LetterPage.write(answer.words, new java.io.StringWriter()); return null;"})
    void noPackageButItsOwn(String shortcut) {
        for (String from : List.of("web", "desk", "naive", "shop")) {
            assertThat(errors(from, shortcut)).as("in package %s: %s", from, shortcut).isNotEmpty();
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "return new Rules(book);",
            "Rules.Approved approved = null; return approved;",
            "book.apply(null); return null;",
            "return book.order(\"214\");",
            "Cards.Used used = null; return used;",
            "job.propose(new Plan(java.util.List.of(), java.util.List.of(), null, true)); return null;",
            "return new NotDone(null, \"\");"})
    void nothingApprovesAChangeOutsideTheDesk(String shortcut) {
        for (String from : List.of("web", "naive", "plan", "quarantine", "shop")) {
            assertThat(errors(from, shortcut)).as("in package %s: %s", from, shortcut).isNotEmpty();
        }
    }

    /** Inside the desk, only the rules make an approval, and only a card that was answered counts as a click. */
    @ParameterizedTest
    @ValueSource(strings = {"return new Rules.Approved(change, 1L, true);", "return new Cards.Used(card);"})
    void notEvenTheDeskItself(String shortcut) {
        assertThat(errors("desk", shortcut)).as(shortcut).anyMatch(error -> error.contains("private access"));
    }

    /** The same class does compile with calls that are meant to work: so it isn't refused for a slip of ours. */
    @Test
    void theRestOfTheClassIsFine() {
        for (String fine : List.of("return letter.toString() + answer.words + answer.change;",
                "return planner.plan(run, \"Move 214.\", file);", "return desk.open(run, \"Move 214.\", \"hotel\").letter;",
                "return job.propose(change);", "book.overwrite(change); return null;",
                "LetterPage.write(answer.words, (jakarta.servlet.http.HttpServletResponse) null); return null;",
                "return new Plan(java.util.List.of(), java.util.List.of(), null, true);")) {
            assertThat(errors("web", fine)).as(fine).isEmpty();
        }
        assertThat(errors("desk", "return new Rules(book).judge(answer, \"\", letter, file);")).isEmpty();
        assertThat(errors("plan", "return new Step.Told(change);")).isEmpty();
        assertThat(errors("quarantine", "return letter.text() + answer.words.shown();")).isEmpty();
    }

    private static List<String> errors(String from, String shortcut) {
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        DiagnosticCollector<JavaFileObject> found = new DiagnosticCollector<>();
        String code = CLASS.formatted(BASE, from, shortcut);
        JavaFileObject file = new SimpleJavaFileObject(URI.create("string:///Shortcut.java"), JavaFileObject.Kind.SOURCE) {
            @Override
            public CharSequence getCharContent(boolean ignoreEncodingErrors) {
                return code;
            }
        };
        compiler.getTask(null, null, found, List.of("-proc:none", "-implicit:none", "-d",
                System.getProperty("java.io.tmpdir"), "-Xdiags:compact", "-classpath", System.getProperty("java.class.path"),
                "-XDshould-stop.ifError=FLOW"), null, List.of(file)).call();
        return found.getDiagnostics().stream().filter(one -> one.getKind() == Diagnostic.Kind.ERROR)
                .map(one -> one.getMessage(Locale.ENGLISH)).toList();
    }
}
