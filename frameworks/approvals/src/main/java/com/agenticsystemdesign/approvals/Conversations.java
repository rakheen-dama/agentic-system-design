package com.agenticsystemdesign.approvals;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** A letter's conversation with the model. LangChain4j keeps the call that waits for a person in there. */
@Component
public class Conversations implements ChatMemoryStore {

    private final JdbcClient jdbc;

    public Conversations(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<ChatMessage> getMessages(Object id) {
        return jdbc.sql("select memory from letters where id = ? and memory is not null").param(id)
                .query(String.class).optional()
                .map(ChatMessageDeserializer::messagesFromJson).orElse(List.of());
    }

    @Override
    public void updateMessages(Object id, List<ChatMessage> messages) {
        jdbc.sql("update letters set memory = ? where id = ?")
                .params(ChatMessageSerializer.messagesToJson(messages), id).update();
    }

    @Override
    public void deleteMessages(Object id) {
        jdbc.sql("update letters set memory = null where id = ?").param(id).update();
    }
}
