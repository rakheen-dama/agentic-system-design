package com.agenticsystemdesign.codereviewbot.graph;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.codereviewbot.support.World;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** Changes that alter what an unedited file means. Each must give the graph a full index of the head would give. */
class OverlayEqualsFullIndexTest {

    private static final Map<String, String> SMALL = Map.of(
            "src/main/java/a/Base.java", "package a; public class Base { public Object make() { return this; } }",
            "src/main/java/a/Child.java", "package a; public class Child extends Base { public void go(Object o) { } }",
            "src/main/java/b/Maker.java", "package b; public class Maker { public a.Child child() { return null; } }",
            // never names Child, Base or their files
            "src/main/java/c/Chain.java", "package c; class Chain { void x(b.Maker m) { m.child().make(); m.child().go(\"\"); } }",
            "src/main/java/d/Star.java", "package d; import a.*; class Star { Base base; Missing missing; }");

    static Stream<Arguments> changes() {
        return Stream.of(
                Arguments.of("an overload that wins", "src/main/java/a/Child.java",
                        "package a; public class Child extends Base { public void go(Object o) { } public void go(String s) { } }"),
                Arguments.of("an override in the middle", "src/main/java/a/Child.java",
                        "package a; public class Child extends Base { public Object make() { return 1; } public void go(Object o) { } }"),
                Arguments.of("a parent's method removed", "src/main/java/a/Base.java", "package a; public class Base { }"),
                Arguments.of("another return type", "src/main/java/b/Maker.java",
                        "package b; public class Maker { public a.Base child() { return null; } }"),
                Arguments.of("a type that shadows an import", "src/main/java/d/Base.java", "package d; class Base { }"),
                Arguments.of("a type that was missing", "src/main/java/a/Missing.java", "package a; public class Missing { }"),
                Arguments.of("a deleted type", "src/main/java/a/Child.java", null),
                Arguments.of("a new parent", "src/main/java/a/Child.java",
                        "package a; public class Child { public Object make() { return 2; } public void go(Object o) { } }"),
                Arguments.of("a second type in one file", "src/main/java/a/Base.java",
                        "package a; public class Base { public Object make() { return this; } } class Extra { }"),
                Arguments.of("code that doesn't compile", "src/main/java/a/Child.java",
                        "package a; public class Child extends Base { public void go(Object o) { "));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("changes")
    void baseAndOverlayAreTheHeadsFullIndex(String change, String path, String text) {
        var indexer = new JavaIndexer();
        Map<String, String> after = new TreeMap<>(SMALL);
        if (text == null) {
            after.remove(path);
        } else {
            after.put(path, text);
        }
        Map<String, FileFacts> base = indexer.index(SMALL);
        assertThat(PullRequestOverlay.of(indexer, base, SMALL, after).over(base)).isEqualTo(indexer.index(after));
    }

    @Test
    void modulesAndOddFileNamesAreIndexedToo() {
        Map<String, String> before = Map.of(
                "module-a/src/main/java/p/A.java", "package p; public class A { public int one() { return 1; } }",
                "module-b/src/main/java/q/B.java", "package q; class B { int x(p.A a) { return a.one(); } }",
                "docs/[old] 100% #1?/Sample.java", "class Sample { }");
        Map<String, String> after = new TreeMap<>(before);
        after.put("module-a/src/main/java/p/A.java", "package p; public class A { public long one() { return 1; } }");
        var indexer = new JavaIndexer();
        Map<String, FileFacts> base = indexer.index(before);
        assertThat(base).containsOnlyKeys(before.keySet());
        assertThat(CodeGraphTest.callers(base, "p.A#one()")).containsExactly("module-b/src/main/java/q/B.java:1");
        var overlay = PullRequestOverlay.of(indexer, base, before, after);
        assertThat(overlay.replaced()).contains("module-b/src/main/java/q/B.java");
        assertThat(overlay.over(base)).isEqualTo(indexer.index(after));
    }

    @Test
    void aTypeThatMovesToAnotherPackageIsNewToWhoeverWritesItsName() {
        Map<String, String> before = Map.of("src/main/java/o/Foo.java", "package o; public class Foo { }",
                "src/main/java/p/Foo.java", "package p; public class Foo { }",
                "src/main/java/q/V.java", "package q; import o.*; class V { Foo foo; }");
        Map<String, String> after = new TreeMap<>(before);
        after.remove("src/main/java/p/Foo.java");
        after.put("src/main/java/q/Foo.java", "package q; class Foo { }");   // now V's Foo is this one
        var indexer = new JavaIndexer();
        Map<String, FileFacts> base = indexer.index(before);
        assertThat(PullRequestOverlay.of(indexer, base, before, after).over(base)).isEqualTo(indexer.index(after));
    }

    @ParameterizedTest
    @MethodSource("everyFile")
    void deletingAnyFileOfTheRealWorldKeepsTheTwoEqual(String path) {
        var indexer = new JavaIndexer();
        Map<String, String> before = World.base();
        Map<String, String> after = new TreeMap<>(before);
        after.remove(path);
        Map<String, FileFacts> base = indexer.index(before);
        assertThat(PullRequestOverlay.of(indexer, base, before, after).over(base)).isEqualTo(indexer.index(after));
    }

    @ParameterizedTest
    @MethodSource("everyPullRequest")
    void everyPullRequestOfTheWorldKeepsTheTwoEqual(String branch) {
        var indexer = new JavaIndexer();
        Map<String, FileFacts> base = indexer.index(World.base());
        assertThat(PullRequestOverlay.of(indexer, base, World.base(), World.head(branch)).over(base))
                .isEqualTo(indexer.index(World.head(branch)));
    }

    static Stream<String> everyPullRequest() {
        return World.pullRequests().stream();
    }

    static Stream<String> everyFile() {
        return World.base().keySet().stream();
    }
}
