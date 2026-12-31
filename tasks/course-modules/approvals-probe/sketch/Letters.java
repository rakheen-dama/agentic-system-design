package com.agenticsystemdesign.approvals;

import dev.langchain4j.data.message.ChatMessage;
import dev.langchain4j.data.message.ChatMessageDeserializer;
import dev.langchain4j.data.message.ChatMessageSerializer;
import dev.langchain4j.store.memory.chat.ChatMemoryStore;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The customers' letters, each with its conversation. LangChain4j keeps a waiting call in there too. */
public class Letters implements ChatMemoryStore {

    public record Letter(String id, String form, String orderId, String message) { }

    private final JdbcClient jdbc;

    public Letters(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Letter add(String form, String orderId, String message) {
        Letter letter = new Letter("letter-" + UUID.randomUUID(), form, orderId, message);
        jdbc.sql("insert into letters (id, form, order_id, message) values (?, ?, ?, ?)")
                .params(letter.id(), form, orderId, message).update();
        return letter;
    }

    public Letter find(String id) {
        return jdbc.sql("select id, form, order_id, message from letters where id = ?").param(id)
                .query(Letter.class).single();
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
