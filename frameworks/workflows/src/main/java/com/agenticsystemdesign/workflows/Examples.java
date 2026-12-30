package com.agenticsystemdesign.workflows;

import com.agenticsystemdesign.workflows.chain.Exhibit;
import com.agenticsystemdesign.workflows.loop.Notice;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tools.jackson.dataformat.yaml.YAMLMapper;

/** The inputs that come with the app: a museum's objects, a contract, and notices with a first draft. */
public final class Examples {

    private record Museum(List<Exhibit.Maker> makers, List<Item> exhibits) { }

    private record Item(String id, String title, String description, List<String> notes) { }

    private record Entry(String request, String facts, List<String> mustSay, List<String> unsure,
                         Map<String, String> drafts) { }

    /** @param first the draft that the loop starts from */
    public record Draft(Notice notice, String first) { }

    private static final Museum MUSEUM = yaml("/museum.yaml", Museum.class);
    private static final Entry[] NOTICES = yaml("/notices.yaml", Entry[].class);
    public static final String CONTRACT = new String(bytes("/contract.md"), StandardCharsets.UTF_8);

    private Examples() { }

    public static Optional<Exhibit> exhibit(String id) {
        return MUSEUM.exhibits().stream().filter(item -> item.id().equals(id)).findFirst()
                .map(item -> new Exhibit(item.title(), item.description(), item.notes(), MUSEUM.makers()));
    }

    public static Optional<Draft> draft(String id) {
        for (Entry entry : NOTICES) {
            if (entry.drafts().containsKey(id)) {
                return Optional.of(new Draft(new Notice(entry.request(), entry.facts(), entry.mustSay(),
                        entry.unsure()), entry.drafts().get(id)));
            }
        }
        return Optional.empty();
    }

    private static <T> T yaml(String file, Class<T> type) {
        return YAMLMapper.builder().build().readValue(bytes(file), type);
    }

    private static byte[] bytes(String file) {
        try (InputStream in = Examples.class.getResourceAsStream(file)) {
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(file + " can't be read", e);
        }
    }
}
