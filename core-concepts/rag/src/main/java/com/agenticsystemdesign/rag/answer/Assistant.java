package com.agenticsystemdesign.rag.answer;

import com.agenticsystemdesign.rag.access.AccessScope;
import com.agenticsystemdesign.rag.access.Directory;
import com.agenticsystemdesign.rag.budget.RunBudget;
import com.agenticsystemdesign.rag.retrieve.ContextSet;
import com.agenticsystemdesign.rag.retrieve.PreparedQuery;
import com.agenticsystemdesign.rag.retrieve.QueryPreparer;
import com.agenticsystemdesign.rag.retrieve.Retrieval;
import com.agenticsystemdesign.rag.retrieve.SearchOptions;
import com.agenticsystemdesign.rag.retrieve.Turn;
import com.agenticsystemdesign.rag.trace.Stages;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@code /ask} request path, in the lesson's order: who is asking (now) → the conversation so far (from the
 * server's store) → a standalone search → the passages this person may read → one grounded answer → both turns
 * stored. Each question is its own budget run, so one question can never spend another's allowance.
 */
@Service
public class Assistant {

    private final Directory directory;
    private final ConversationStore conversations;
    private final QueryPreparer preparer;
    private final Retrieval retrieval;
    private final GroundedAnswerer answerer;
    private final RunBudget budget;
    private final AskObserver observer;
    private final TransactionTemplate transaction;

    public Assistant(Directory directory, ConversationStore conversations, QueryPreparer preparer,
                     Retrieval retrieval, GroundedAnswerer answerer, RunBudget budget, AskObserver observer,
                     PlatformTransactionManager transactions) {
        this.transaction = new TransactionTemplate(transactions);
        this.directory = directory;
        this.conversations = conversations;
        this.preparer = preparer;
        this.retrieval = retrieval;
        this.answerer = answerer;
        this.budget = budget;
        this.observer = observer;
    }

    /**
     * @param conversationId null to start a new conversation
     * @throws com.agenticsystemdesign.rag.access.UnknownUserException for someone the directory doesn't know
     * @throws java.util.NoSuchElementException for a conversation that isn't this user's
     */
    public AskResult ask(String userId, String conversationId, String question, SearchOptions options) {
        AccessScope scope = directory.scopeFor(userId);
        String conversation = conversationId != null ? conversationId : conversations.newConversationId();
        List<Turn> history = conversationId != null ? conversations.history(conversationId, userId) : List.of();

        String traceId = "ask-" + UUID.randomUUID();
        budget.open(traceId, null, null);
        Stages stages = new Stages();
        PreparedQuery query = preparer.prepare(traceId, question, history, options, stages);
        ContextSet context = retrieval.retrieve(scope, query, options, stages);
        Answer answer = stages.time("generate", () -> answerer.answer(traceId, query, context));
        stages.note("generate", "citations", answer.citations().size());
        stages.note("generate", "droppedLabels", answer.droppedLabels().size());
        stages.note("generate", "unverifiedQuotes", answer.unverifiedQuotes().size());

        AskResult result = new AskResult(traceId, conversation, userId, answer, context, stages.list(),
                budget.totals(traceId).orElseThrow());
        // One short transaction after generation: the turn pair and the trace commit together, so a failed trace
        // write can't leave an answer in the history that the caller never received (found in review).
        transaction.executeWithoutResult(status -> {
            conversations.append(conversation, userId, question, answer.text());
            observer.onAsk(result);
        });
        return result;
    }
}
