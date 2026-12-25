package com.agenticsystemdesign.dataanalystagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.answer.Results;
import com.agenticsystemdesign.dataanalystagent.answer.SavedResult;
import com.agenticsystemdesign.dataanalystagent.compile.Compiler;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.Ran;
import com.agenticsystemdesign.dataanalystagent.oneoff.OneOffSql;
import com.agenticsystemdesign.dataanalystagent.read.Reading;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassModel;
import java.lang.classfile.constantpool.MemberRefEntry;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;

/** What "official" rests on. Access modifiers alone don't say who uses a door, so this reads the class files. */
class OneWayInTest {

    private static final String CONSTRUCTOR = "<init>";
    private static final String READ = "com.agenticsystemdesign.dataanalystagent.read.";

    @Test
    void readingsOfficialQueriesAndResultsHaveNoOtherWayIn() throws Exception {
        Class<?> match = Class.forName("com.agenticsystemdesign.dataanalystagent.read.Wordings$Match");
        Class<?> claimed = Class.forName("com.agenticsystemdesign.dataanalystagent.read.Offers$Claimed");
        for (Class<?> type : List.of(Reading.class, OfficialQuery.class, match, claimed)) {
            assertThat(type.getDeclaredConstructors()).allMatch(made -> Modifier.isPrivate(made.getModifiers()));
            assertThat(type).isFinal();
            assertThat(callers(type, CONSTRUCTOR, "")).containsExactly(type.getName().replaceFirst("\\$.*", ""));
        }
        assertThat(Ran.class.getDeclaredConstructors()).allMatch(made -> made.getModifiers() == 0, "package-private");
        assertThat(Ran.class).isFinal();

        // An official figure needs a sentence that its owner agreed to, or an offer that whoever asked picked.
        assertThat(factories(Reading.class)).containsExactly("of", "of");
        assertThat(callers(Reading.class, "of", "Wordings$Match")).containsExactly(READ + "QuestionReader");
        assertThat(callers(Reading.class, "of", "Offers$Claimed")).containsExactly(READ + "Offers");
        assertThat(callers(OfficialQuery.class, "of", "")).containsExactly(Compiler.class.getName());
        assertThat(callers(Ran.class, CONSTRUCTOR, "")).containsExactly(Gate.class.getName());
        assertThat(factories(OfficialQuery.class)).containsExactly("of");
        assertThat(factories(Ran.class)).isEmpty();
        assertThat(Results.class.getMethods()).filteredOn(method -> method.getReturnType() == SavedResult.class)
                .singleElement().satisfies(save ->
                        assertThat(save.getParameterTypes()).containsExactly(UUID.class, Ran.class));

        // The comparisons may compile what nobody agreed to. That is a text, and they run it without a login of its own.
        assertThat(callers(Compiler.class, "sql", "Meaning")).containsExactlyInAnyOrder(Compiler.class.getName(),
                "com.agenticsystemdesign.dataanalystagent.web.ComparisonController");
        assertThat(callers(Gate.class, "run", "")).containsExactlyInAnyOrder(
                "com.agenticsystemdesign.dataanalystagent.desk.Desk", OneOffSql.class.getName());
    }

    /** Methods of the type itself that could hand out a new one. */
    private static List<String> factories(Class<?> type) {
        return Stream.of(type.getDeclaredMethods()).filter(method -> method.getReturnType() == type)
                .map(Method::getName).toList();
    }

    /**
     * The outermost classes of the app that call this member or refer to it, as in {@code Reading::of}.
     *
     * @param takes a piece of its parameters' types, for one of several of the same name
     */
    private static Set<String> callers(Class<?> owner, String member, String takes) throws Exception {
        String ownerName = owner.getName().replace('.', '/');
        Path app = Path.of(owner.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> files = Files.walk(app)) {
            return files.filter(file -> file.toString().endsWith(".class")).map(OneWayInTest::parse)
                    .filter(code -> StreamSupport.stream(code.constantPool().spliterator(), false)
                            .anyMatch(entry -> entry instanceof MemberRefEntry used
                                    && used.owner().asInternalName().equals(ownerName)
                                    && used.name().equalsString(member)
                                    && used.type().stringValue().contains(takes)))
                    .map(code -> code.thisClass().asInternalName().replace('/', '.').replaceFirst("\\$.*", ""))
                    .filter(name -> !name.endsWith("Test")) // they are beside the app in some runs
                    .collect(Collectors.toSet());
        }
    }

    private static ClassModel parse(Path file) {
        try {
            return ClassFile.of().parse(file);
        } catch (IOException e) {
            throw new IllegalStateException("can't read " + file, e);
        }
    }
}
