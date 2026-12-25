package com.agenticsystemdesign.dataanalystagent.oneoff;

import com.agenticsystemdesign.dataanalystagent.gateway.Message;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelGateway;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelRequest;
import com.agenticsystemdesign.dataanalystagent.gateway.ModelResponse;
import com.agenticsystemdesign.dataanalystagent.run.Run;
import java.util.List;

/** The model that writes queries. {@link QueryWriterConfig} says which one. */
public class QueryWriter {

    static final int MAX_TOKENS = 900;

    private final ModelGateway model;

    QueryWriter(ModelGateway model) {
        this.model = model;
    }

    public ModelResponse write(Run run, List<Message> messages) {
        return model.complete(run, new ModelRequest("one-off-sql", messages, List.of(), MAX_TOKENS, false, null, 0.0));
    }
}
