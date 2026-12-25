package com.agenticsystemdesign.dataanalystagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.dataanalystagent.answer.Results;
import com.agenticsystemdesign.dataanalystagent.compile.Compiler;
import com.agenticsystemdesign.dataanalystagent.compile.OfficialQuery;
import com.agenticsystemdesign.dataanalystagent.gate.Gate;
import com.agenticsystemdesign.dataanalystagent.gate.Ran;
import com.agenticsystemdesign.dataanalystagent.read.QuestionReader;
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

    @Test
    void readingsOfficialQueriesAndResultsHaveNoOtherWayIn() throws Exception {
        for (Class<?> type : List.of(Reading.class, OfficialQuery.class)) {
            assertThat(type.getDeclaredConstructors()).allMatch(made -> Modifier.isPrivate(made.getModifiers()));
            assertThat(type).isFinal();
            assertThat(callers(type, CONSTRUCTOR)).containsExactly(type.getName());
        }
        assertThat(Ran.class.getDeclaredConstructors()).allMatch(made -> made.getModifiers() == 0, "package-private");
        assertThat(Ran.class).isFinal();

        assertThat(callers(Reading.class, "of")).containsExactly(QuestionReader.class.getName());
        assertThat(callers(OfficialQuery.class, "of")).containsExactly(Compiler.class.getName());
        assertThat(callers(Ran.class, CONSTRUCTOR)).isSubsetOf(Gate.class.getName());

        assertThat(factories(Reading.class)).containsExactly("of");
        assertThat(factories(OfficialQuery.class)).containsExactly("of");
        assertThat(factories(Ran.class)).isEmpty();
        assertThat(Results.class.getMethods()).singleElement()
                .satisfies(save -> assertThat(save.getParameterTypes()).containsExactly(UUID.class, Ran.class));
    }

    /** Methods of the type itself that could hand out a new one. */
    private static List<String> factories(Class<?> type) {
        return Stream.of(type.getDeclaredMethods()).filter(method -> method.getReturnType() == type)
                .map(Method::getName).toList();
    }

    /** The outermost classes of the app that call this member or refer to it, as in {@code Reading::of}. */
    private static Set<String> callers(Class<?> owner, String member) throws Exception {
        String ownerName = owner.getName().replace('.', '/');
        Path app = Path.of(owner.getProtectionDomain().getCodeSource().getLocation().toURI());
        try (Stream<Path> files = Files.walk(app)) {
            return files.filter(file -> file.toString().endsWith(".class")).map(OneWayInTest::parse)
                    .filter(code -> StreamSupport.stream(code.constantPool().spliterator(), false)
                            .anyMatch(entry -> entry instanceof MemberRefEntry used
                                    && used.owner().asInternalName().equals(ownerName)
                                    && used.name().equalsString(member)))
                    .map(code -> code.thisClass().asInternalName().replace('/', '.').replaceFirst("\\$.*", ""))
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
