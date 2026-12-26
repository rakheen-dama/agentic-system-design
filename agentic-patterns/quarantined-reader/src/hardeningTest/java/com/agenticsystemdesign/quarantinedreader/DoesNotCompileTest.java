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

    /**
     * Tried from the packages that have a letter in their hands, and from one that has nothing to do with it. Behind the
     * bar stands what the compiler has to say: a method that was only renamed is another error.
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "return letter.text(); | is not public",
            "return answer.words.shown(); | is not public",
            "return new Letter(\"office@harrowmere.example\", \"text\").text(); | is not public",
            "return planner.plan(run, letter, file); | Letter cannot be converted to java.lang.String",
            "return planner.plan(run, answer.words, file); | DairyWords cannot be converted to java.lang.String",
            "return new Step.Told(answer.change); | is not public",
            "return new Step.Ask(order, Field.Of.WHEELS, false); | is not public",
            "return (Step) new Step(null) { }; | must not extend sealed classes",
            "return new LetterAnswer(change.field(), change, null, answer.words, false); | is not public",
            "return new DairyWords(\"words\", \"words\", true); | is not public",
            "return new Change.NewAccount(\"60-83-12 71904456\"); | cannot find symbol",
            "return new Change() { public String order() { return \"214\"; } }; | must not extend sealed classes",
            "LetterPage.write(answer.words, new java.io.StringWriter()); return null; | StringWriter cannot be converted"})
    void noPackageButItsOwn(String shortcut) {
        for (String from : List.of("web", "desk", "naive", "shop")) {
            assertRefused(from, shortcut);
        }
    }

    /** The package that has the letter's values in its hands can't pass one on as Orla's either. */
    @Test
    void notEvenTheReaderWritesAStep() {
        assertRefused("quarantine", "return new Step.Told(answer.change); | is not public");
        assertRefused("quarantine", "return new Step.Ask(order, Field.Of.WHEELS, false); | is not public");
        assertRefused("quarantine", "return planner.plan(run, answer.words, file); | DairyWords cannot be converted to java.lang.String");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "return new Rules(book); | class Rules",
            "Rules.Approved approved = null; return approved; | package Rules does not exist",
            "book.apply(null); return null; | is not public",
            "return book.order(\"214\"); | is not public",
            "Cards.Used used = null; return used; | package Cards does not exist",
            "job.propose(new Plan(java.util.List.of(), java.util.List.of(), null, true)); return null; | is not public",
            "return new NotDone(null, \"\"); | is not public"})
    void nothingApprovesAChangeOutsideTheDesk(String shortcut) {
        for (String from : List.of("web", "naive", "plan", "quarantine", "shop")) {
            assertRefused(from, shortcut);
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
        assertThat(errors("desk", "return new Rules(book).judge(answer, \"\", file);")).isEmpty();
        assertThat(errors("desk", "Rules.Approved approved = null; Cards.Used used = null; return approved;")).isEmpty();
        assertThat(errors("plan", "return new Step.Told(change);")).isEmpty();
        assertThat(errors("quarantine", "return letter.text() + answer.words.shown();")).isEmpty();
    }

    private static void assertRefused(String from, String shortcut) {
        String[] parts = shortcut.split(" \\| ");
        assertThat(errors(from, parts[0])).as("in package %s: %s", from, parts[0]).anyMatch(error -> error.contains(parts[1]));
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
