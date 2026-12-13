package com.agenticsystemdesign.evals.gateway;

import com.agenticsystemdesign.evals.AgentProperties;
import com.agenticsystemdesign.evals.budget.PriceTable;
import com.agenticsystemdesign.evals.budget.RunBudget;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.web.client.RestClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hands out one gateway per model (each version's agent model, the judge model), all sharing one budget ledger and
 * one price table. With {@code agent.model.provider=scripted} (tests, CI) every model is a scripted one, keyed by
 * name. Guarantee: one local model resident: before a call to an Ollama model, the one used last is unloaded.
 */
public class ModelRegistry {

    private final AgentProperties props;
    private final RestClient.Builder restClient;
    private final JsonMapper json;
    private final RunBudget budget;
    private final PriceTable prices;
    private final Map<ModelRef, ModelGateway> gateways = new ConcurrentHashMap<>();
    private final Map<String, ScriptedModel> scripted = new ConcurrentHashMap<>();
    private final Object residencyLock = new Object();
    private OllamaModel resident;

    public ModelRegistry(AgentProperties props, RestClient.Builder restClient, JsonMapper json, RunBudget budget,
                         PriceTable prices) {
        this.props = props;
        this.restClient = restClient;
        this.json = json;
        this.budget = budget;
        this.prices = prices;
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
            case "ollama" -> new OllamaModel(restClient, json, props.ollama().baseUrl(), ref.model(),
                    props.model().contextWindow(), props.connectTimeout(), props.responseTimeout(),
                    this::makeResident);
            case "anthropic" -> AnthropicModel.fromEnv(ref.model(), props.anthropic().contextWindow(),
                    props.responseTimeout(), json);
            default -> throw new IllegalStateException(
                    "provider must be scripted, ollama or anthropic, not " + ref.provider());
        };
        prices.priceOf(adapter.model()); // fail on first use, not mid-run, if the model has no price
        return new ModelGateway(adapter, budget, prices, props.retry());
    }

    /** Before each Ollama call: unloads whichever local model was used last if it isn't {@code next}. */
    private void makeResident(OllamaModel next) {
        synchronized (residencyLock) {
            if (resident != null && resident != next) {
                resident.unload();
            }
            resident = next;
        }
    }
}
