package com.agenticsystemdesign.promptchaining.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The type rule rests on this: a second way to make a checked value would be a way round its gate. */
class CheckedTypesTest {

    @Test
    void checkedTypesHaveNoOtherWayIn() {
        for (Class<?> type : List.of(CheckedFacts.class, CheckedText.class)) {
            assertThat(type.getDeclaredConstructors()).allMatch(CheckedTypesTest::isPrivate);
            assertThat(Modifier.isFinal(type.getModifiers())).isTrue();
            assertThat(type.getDeclaredClasses()).as("a nested class could call the constructor").isEmpty();
            assertThat(type.getDeclaredMethods()).as("no copy with other facts in it")
                    .noneMatch(method -> method.getReturnType() == type);
            List<Method> factories = Arrays.stream(type.getDeclaredMethods())
                    .filter(method -> Modifier.isStatic(method.getModifiers()))
                    .filter(method -> !Modifier.isPrivate(method.getModifiers())).toList();
            assertThat(factories).singleElement().satisfies(check ->
                    assertThat(check.getGenericReturnType().getTypeName())
                            .isEqualTo(Outcome.class.getName() + "<" + type.getName() + ">"));
        }
    }

    private static boolean isPrivate(Constructor<?> constructor) {
        return Modifier.isPrivate(constructor.getModifiers());
    }
}
