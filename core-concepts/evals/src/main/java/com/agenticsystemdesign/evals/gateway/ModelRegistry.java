package com.agenticsystemdesign.evals.gateway;

import com.agenticsystemdesign.evals.AgentProperties;
import com.agenticsystemdesign.evals.budget.PriceTable;
import com.agenticsystemdesign.evals.budget.RunBudget;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hands out one gateway per model: the agent model of each system version and the judge model. Every gateway
 * shares the run budget ledger and the price table, so an eval run's agent calls and judge calls count against
 * the same caps.
 *
 * <p>When {@code agent.model.provider} is {@code scripted} (tests, CI), every model resolves to a scripted one,
 * keyed by its name, so a test can script the agent and the judge separately and no real model is ever called.
 *
 * <p>Ollama models take turns: before a call to one local model, the one used last is unloaded. The laptop never
 * holds the agent and the judge at once (CLAUDE.md "Memory"); an eval run therefore runs every trial first and
 * grades afterwards, so the swap happens once per phase, not once per trial.
 */
public class ModelRegistry {

    private final AgentProperties props;
    private final RestClient.Builder restClient;
    private final JsonMapper json;
    private final RunBudget budget;
    private final PriceTable prices;
    private final CallObserver observer;
    private final Map<ModelRef, ModelGateway> gateways = new ConcurrentHashMap<>();
    private final Map<String, ScriptedModel> scripted = new ConcurrentHashMap<>();
    private final Object residencyLock = new Object();
    private OllamaModel resident;

    public ModelRegistry(AgentProperties props, RestClient.Builder restClient, JsonMapper json, RunBudget budget,
                         PriceTable prices, CallObserver observer) {
        this.props = props;
        this.restClient = restClient;
        this.json = json;
        this.budget = budget;
        this.prices = prices;
        this.observer = observer;
    }

    public ModelGateway gateway(ModelRef ref) {
        return gateways.computeIfAbsent(resolve(ref), this::create);
    }

    /** The scripted model behind {@code model}'s name (tests only: everything is scripted there). */
    public ScriptedModel scripted(String model) {
        return scripted.computeIfAbsent(model, m -> new ScriptedModel(props.model().contextWindow()));
    }

    public boolean allScripted() {
        return "scripted".equals(props.model().provider());
    }

    private ModelRef resolve(ModelRef ref) {
        return allScripted() ? new ModelRef("scripted", ref.model()) : ref;
    }

    private ModelGateway create(ModelRef ref) {
        ModelAdapter adapter = switch (ref.provider()) {
            case "scripted" -> scripted(ref.model());
            case "ollama" -> new TakingTurns(new OllamaModel(restClient, json, props.ollama().baseUrl(), ref.model(),
                    props.model().contextWindow(), props.connectTimeout(), props.responseTimeout()));
            case "anthropic" -> AnthropicModel.fromEnv(ref.model(), props.anthropic().contextWindow(),
                    props.responseTimeout(), json);
            default -> throw new IllegalStateException(
                    "provider must be scripted, ollama or anthropic, not " + ref.provider());
        };
        prices.priceOf(adapter.model()); // fail on first use, not mid-run, if the model has no price
        return new DefaultModelGateway(adapter, budget, prices, props.retry(), DefaultModelGateway.Sleeper.REAL,
                observer);
    }

    /** Unloads whichever local model was used last if it isn't {@code next}. */
    private void makeResident(OllamaModel next) {
        synchronized (residencyLock) {
            if (resident != null && resident != next) {
                resident.unload();
            }
            resident = next;
        }
    }

    /** An Ollama adapter that makes itself the one resident local model before each call. */
    private final class TakingTurns implements ModelAdapter {

        private final OllamaModel ollama;

        TakingTurns(OllamaModel ollama) {
            this.ollama = ollama;
        }

        @Override
        public ModelResponse complete(ModelRequest request) {
            makeResident(ollama);
            return ollama.complete(request);
        }

        @Override
        public String provider() {
            return ollama.provider();
        }

        @Override
        public String model() {
            return ollama.model();
        }

        @Override
        public int contextWindow() {
            return ollama.contextWindow();
        }

        @Override
        public double charsPerToken() {
            return ollama.charsPerToken();
        }
    }
}
