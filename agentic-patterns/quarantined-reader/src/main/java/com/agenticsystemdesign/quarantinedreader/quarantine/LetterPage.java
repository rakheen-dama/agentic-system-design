package com.agenticsystemdesign.quarantinedreader.quarantine;

import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.http.MediaType;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ValueSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;

/**
 * The one place that prints a dairy's words: into the response to a person. It takes no writer, so nobody can print
 * them into a text and hand that to a model. Every other JSON mapper finds nothing to print in {@link DairyWords}.
 */
public final class LetterPage {

    private static final JsonMapper JSON = JsonMapper.builder().addModule(new SimpleModule()
            .addSerializer(DairyWords.class, new ValueSerializer<>() {
                @Override
                public void serialize(DairyWords words, JsonGenerator json, SerializationContext context) {
                    json.writeString(words.shown());
                }
            })).build();

    private LetterPage() { }

    public static void write(Object page, HttpServletResponse toOrla) throws IOException {
        toOrla.setContentType(MediaType.APPLICATION_JSON_VALUE);
        toOrla.setCharacterEncoding("UTF-8");
        JSON.writeValue(toOrla.getWriter(), page);
    }
}
