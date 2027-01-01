package com.agenticsystemdesign.deepresearchagent;

import static org.assertj.core.api.Assertions.assertThat;

import com.agenticsystemdesign.deepresearchagent.gateway.ModelGateway;
import com.agenticsystemdesign.deepresearchagent.gateway.ToolDefinition;
import com.agenticsystemdesign.deepresearchagent.library.SavedPage;
import com.agenticsystemdesign.deepresearchagent.question.Proposer;
import com.agenticsystemdesign.deepresearchagent.reader.Reader;
import com.agenticsystemdesign.deepresearchagent.search.Page;
import com.agenticsystemdesign.deepresearchagent.search.Web;
import java.io.IOException;
import java.lang.classfile.ClassFile;
import java.lang.classfile.constantpool.ClassEntry;
import java.lang.classfile.constantpool.Utf8Entry;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** Who knows whom in the module's path, read from its compiled classes. */
class OneWayToTheModelTest {

    private static final String BASE = "com/agenticsystemdesign/deepresearchagent/";
    private static final Set<String> PATH = Set.of("search", "question", "library", "reader", "sources", "research", "ledger", "report");

    /** A class of the module's path, and the text of everything that it names. */
    private final Map<String, Set<String>> names = names();

    @Test
    void onlyTheProposerAndTheReaderAskAModel() {
        assertThat(whoNames(ModelGateway.class)).containsExactlyInAnyOrder(name(Proposer.class), name(Reader.class));
        assertThat(whoNames(ToolDefinition.class)).as("and neither gives it a tool").isEmpty();
    }

    @Test
    void theProposerKnowsNoPageAndNoWeb() {
        assertThat(names.get(name(Proposer.class))).noneMatch(text -> text.contains(name(Page.class) + ";")
                || text.contains(name(Web.class)) || text.contains(name(SavedPage.class)));
    }

    @Test
    void nothingInTheModulesPathKnowsTheRivals() {
        assertThat(names.entrySet().stream().filter(one -> one.getValue().stream().anyMatch(text -> text.contains(BASE + "rivals/")))
                .map(Map.Entry::getKey)).isEmpty();
        assertThat(names).hasSizeGreaterThan(25);
    }

    private Set<String> whoNames(Class<?> type) {
        return names.entrySet().stream().filter(one -> one.getValue().stream().anyMatch(text -> text.contains(name(type))))
                .map(one -> one.getKey().replaceAll("\\$.*", "")).collect(Collectors.toSet());
    }

    private static String name(Class<?> type) {
        return type.getName().replace('.', '/');
    }

    private static Map<String, Set<String>> names() {
        Map<String, Set<String>> names = new TreeMap<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath*:" + BASE + "*/*.class")) {
                var type = ClassFile.of().parse(file.getContentAsByteArray());
                String name = type.thisClass().asInternalName();
                if (PATH.contains(name.substring(BASE.length()).split("/")[0]) && !name.contains("Test")) {
                    names.put(name, StreamSupport.stream(type.constantPool().spliterator(), false)
                            .map(entry -> entry instanceof Utf8Entry text ? text.stringValue()
                                    : entry instanceof ClassEntry other ? other.asInternalName() : "")
                            .collect(Collectors.toCollection(TreeSet::new)));
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        return names;
    }
}
