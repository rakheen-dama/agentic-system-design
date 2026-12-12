package com.agenticsystemdesign.llmfundamentals.conversation;

import com.agenticsystemdesign.llmfundamentals.conversation.ConversationStore.Turn;
import com.agenticsystemdesign.llmfundamentals.gateway.ModelResponse;
import java.util.List;

/**
 * The part of a conversation that goes into one request.
 *
 * @param summary  a summary of the turns left out, or null when nothing is left out
 * @param recalled an older turn brought back because the new question seems to refer to it, or null
 * @param recent   the turns sent word for word
 * @param omitted  how many turns were left out of the request (they stay in the store)
 * @param summaryCalls the model calls that refreshed the summary for this request (usually none)
 */
public record ConversationView(String summary, Turn recalled, List<Turn> recent, int omitted,
                               List<ModelResponse> summaryCalls) {

    public static final ConversationView EMPTY = new ConversationView(null, null, List.of(), 0, List.of());
}
