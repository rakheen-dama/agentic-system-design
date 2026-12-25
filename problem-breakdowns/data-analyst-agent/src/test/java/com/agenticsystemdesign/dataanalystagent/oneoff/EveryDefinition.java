package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.catalogue.Catalogue;
import com.agenticsystemdesign.dataanalystagent.desk.Calendar;
import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The strongest rival: the clean tables, and what all ten agreed figures mean, copied from the catalogue. Everything
 * else is as in {@link SqlPrompt}.
 */
public class EveryDefinition extends SqlPrompt {

    private final String definitions;

    public EveryDefinition(Calendar calendar, Catalogue catalogue) {
        super(calendar);
        this.definitions = catalogue.figures().stream()
                .map(figure -> "\n- " + figure.name().replace('_', ' ') + ": " + figure.meaning() + ".")
                .collect(Collectors.joining());
    }

    @Override
    public List<Message> messages(String question) {
        return messages(CLEAN_TABLES + definitions, question);
    }
}
