package com.agenticsystemdesign.memory.support;

import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.gateway.ModelRequest;
import com.agenticsystemdesign.memory.gateway.ModelResponse;
import com.agenticsystemdesign.memory.gateway.ScriptedModel;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Plays the model that reads messages: a test says what it finds in which sentence, and how it describes it. */
public final class ReadingModel implements Function<ModelRequest, ModelResponse> {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern LINE = Pattern.compile("(?m)^(?:One line of it|The line to judge): \"(.*)\"$");

    /** @param leftover only the second question finds it */
    private record Script(String words, Subject subject, String about, String time, String file, boolean leftover) { }

    private final List<Script> scripts = new ArrayList<>();

    /** The sentence with these words tells the subject something new, for good. */
    public ReadingModel changes(Subject subject, String words) {
        return says(subject, words, "THIS_CUSTOMER", "NOW_ON", "DIFFERENT");
    }

    /** The same, from the one date in the sentence. */
    public ReadingModel announces(Subject subject, String words) {
        return says(subject, words, "THIS_CUSTOMER", "FROM_DATE", "DIFFERENT");
    }

    public ReadingModel says(Subject subject, String words, String about, String time, String file) {
        scripts.add(new Script(words, subject, about, time, file, false));
        return this;
    }

    public ReadingModel findsOnlyWhenAskedAgain(Subject subject, String words, String about, String time, String file) {
        scripts.add(new Script(words, subject, about, time, file, true));
        return this;
    }

    @Override
    public ModelResponse apply(ModelRequest request) {
        String prompt = request.messages().getLast().content();
        ObjectNode reply = JSON.createObjectNode();
        switch (request.purpose()) {
            case "copy" -> {
                for (Subject subject : Subject.values()) {
                    reply.put(subject.name(), scripts.stream().filter(script -> script.subject() == subject
                            && !script.leftover() && prompt.contains(script.words())).map(Script::words).findFirst()
                            .orElse(""));
                }
            }
            case "leftover" -> reply.put("subject", scripts.stream().filter(script -> script.leftover()
                            && line(prompt).contains(script.words())).map(script -> script.subject().name()).findFirst()
                    .orElse(request.responseSchema().at("/properties/subject/enum/0").asString()));
            case "judge" -> {
                Script script = scripts.stream().filter(one -> line(prompt).contains(one.words())
                        && prompt.startsWith("Subject: " + one.subject() + ",")).findFirst()
                        .orElse(new Script("", null, "THIS_CUSTOMER", "NOW_ON", "SAME", true));
                reply.put("about", script.about()).put("time", script.time());
                if (request.responseSchema().at("/properties/file").isObject()) {
                    reply.put("file", script.file());
                }
            }
            default -> throw new AssertionError("nobody told me what to say to " + request.purpose());
        }
        return ScriptedModel.reply(reply.toString());
    }

    /** A whole reply of the copy step that has found one thing. */
    public static String copied(Subject told, String sentence) {
        ObjectNode reply = JSON.createObjectNode();
        for (Subject subject : Subject.values()) {
            reply.put(subject.name(), subject == told ? sentence : "");
        }
        return reply.toString();
    }

    private static String line(String prompt) {
        Matcher line = LINE.matcher(prompt);
        return line.find() ? line.group(1) : "";
    }
}
