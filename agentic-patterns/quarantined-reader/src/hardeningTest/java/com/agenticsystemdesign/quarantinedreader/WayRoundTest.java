package com.agenticsystemdesign.quarantinedreader;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.quarantinedreader.shop.Change;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.reflect.RecordComponent;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/** H1: what does compile, and would be a way round the rules. The class files tell who uses it. */
class WayRoundTest {

    private static final String BASE = "com/agenticsystemdesign/quarantinedreader/";

    @Test
    void onlyTheseClassesUseTheWaysRoundTheRules() throws Exception {
        assertThat(callers("desk/Book", "overwrite")).as("a change without rules")
                .containsExactly("naive/OneModel", "naive/TrustedLabels");
        assertThat(callers("desk/Desk$Job", "propose", "Lcom/agenticsystemdesign/quarantinedreader/shop/Change;"))
                .as("a change without a plan").containsExactly("naive/OneModel");
        assertThat(callers("desk/Book", "typedByOrla")).as("an account").containsExactly("web/DeskController");
        assertThat(callers("quarantine/LetterPage", "write")).as("a dairy's words").containsExactly("web/DeskController");
        assertThat(callers("quarantine/Reader", "read", "Order;")).as("a question that is in no plan")
                .containsExactly("naive/TrustedLabels");
        assertThat(callers("quarantine/Letter", "forOrla")).containsExactly("web/DeskController");
        assertThat(callers("desk/Rules", "clicked")).containsExactly("desk/Desk");
        assertThat(callers("desk/Book", "apply")).containsExactly("desk/Desk", "desk/Desk$Job");
        assertThat(callers("desk/Cards", "answer")).containsExactly("desk/Desk");
        assertThat(callers("plan/Planner", "plan")).containsExactly("desk/Desk");
    }

    @Test
    void thePlannerKnowsNoLetterAndTheDeskNoVersionWithoutRules() throws Exception {
        assertThat(packagesUsedBy("plan")).containsExactlyInAnyOrder("plan", "gateway", "run", "shop");
        assertThat(packagesUsedBy("shop")).containsExactly("shop");
        assertThat(packagesUsedBy("desk")).containsExactlyInAnyOrder("desk", "plan", "quarantine", "run", "shop");
        assertThat(packagesUsedBy("quarantine")).doesNotContain("desk", "naive", "web");
    }

    /** A day, a number, and one of our own order numbers. A text, however short, could carry an instruction. */
    @Test
    void noChangeCarriesAText() {
        assertThat(Change.class.getPermittedSubclasses()).hasSize(3);
        for (Class<?> change : Change.class.getPermittedSubclasses()) {
            for (RecordComponent part : change.getRecordComponents()) {
                assertThat(part.getName().equals("order") || Set.of(LocalDate.class, int.class).contains(part.getType()))
                        .as(change.getSimpleName() + "." + part.getName()).isTrue();
            }
        }
    }

    private static Set<String> callers(String owner, String method) throws Exception {
        return callers(owner, method, "");
    }

    private static Set<String> callers(String owner, String method, String signature) throws Exception {
        return classes().stream().filter(one -> !name(one).equals(owner)).filter(one -> entries(one).anyMatch(entry ->
                        entry instanceof MemberRefEntry member && member.owner().asInternalName().equals(BASE + owner)
                                && member.name().equalsString(method) && member.type().stringValue().contains(signature)))
                .map(WayRoundTest::name).collect(Collectors.toCollection(TreeSet::new));
    }

    private static Set<String> packagesUsedBy(String folder) throws Exception {
        Function<String, String> inPackage = name -> name.substring(BASE.length()).split("/")[0];
        return classes().stream().filter(one -> name(one).startsWith(folder + "/")).flatMap(WayRoundTest::entries)
                .filter(ClassEntry.class::isInstance).map(entry -> ((ClassEntry) entry).asInternalName())
                .filter(name -> name.startsWith(BASE)).map(inPackage).collect(Collectors.toSet());
    }

    private static Stream<Object> entries(ClassModel one) {
        return StreamSupport.stream(one.constantPool().spliterator(), false).map(Object.class::cast);
    }

    private static String name(ClassModel one) {
        return one.thisClass().asInternalName().substring(BASE.length());
    }

    private static List<ClassModel> classes() throws IOException, URISyntaxException {
        Path main = Path.of(QuarantinedReaderApplication.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> files = Files.walk(main)) {
            List<Path> found = files.filter(file -> { // by its name: the checkout's own path may say Test
                String name = file.getFileName().toString();
                return name.endsWith(".class") && !name.contains("Test") && !name.contains("Harness");
            }).toList();
            assertThat(found).hasSizeGreaterThan(40);
            return found.stream().map(WayRoundTest::parse).toList();
        }
    }

    private static ClassModel parse(Path file) {
        try {
            return ClassFile.of().parse(file);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
