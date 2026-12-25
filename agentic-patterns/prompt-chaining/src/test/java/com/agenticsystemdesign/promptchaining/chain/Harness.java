package com.agenticsystemdesign.promptchaining.chain;

import com.agenticsystemdesign.promptchaining.exhibit.Exhibit;
import com.agenticsystemdesign.promptchaining.exhibit.Exhibits;
import com.agenticsystemdesign.promptchaining.exhibit.MakersFile;
import com.agenticsystemdesign.promptchaining.gateway.Message;
import com.agenticsystemdesign.promptchaining.gateway.ModelGateway;
import com.agenticsystemdesign.promptchaining.gateway.ModelRequest;
import com.agenticsystemdesign.promptchaining.gateway.ModelResponse;
import com.agenticsystemdesign.promptchaining.gateway.Price;
import com.agenticsystemdesign.promptchaining.gateway.Retry;
import com.agenticsystemdesign.promptchaining.gateway.ScriptedModel;
import com.agenticsystemdesign.promptchaining.run.Run;
import java.time.Duration;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The museum's own files, and a chain on a scripted model. What a test doesn't script, {@link #echo} answers. */
public class Harness {

    private static final Pattern FACTS = Pattern.compile("Made by: (.*)\nMade in: (.*)");

    public final ScriptedModel model = new ScriptedModel().respondWith(Harness::echo);
    public final MakersFile makers = new MakersFile();
    public final ModelGateway gateway = new ModelGateway(model, new Price(0.10, 0.50, 0.01), 8192,
            new Retry(1, Duration.ZERO, Duration.ZERO));
    public final GatedStep gated = new GatedStep(gateway);
    public final Chain chain = new Chain(new Steps(gated, makers));
    public final UngatedChain ungated = new UngatedChain(gateway, makers);

    private final Exhibits exhibits = new Exhibits();

    /** The first step's reply, as the model writes it. */
    public static String facts(String maker, int year) {
        return "{\"maker\": \"%s\", \"made_year\": %d}".formatted(maker, year);
    }

    public Exhibit exhibit(String id) {
        return exhibits.find(id).orElseThrow();
    }

    public ChainRecord record(String exhibitId) {
        return new ChainRecord("chain-1", exhibit(exhibitId));
    }

    public ChainReport pass(ChainRecord record) {
        return pass(record, 8, null);
    }

    public ChainReport resumeWith(ChainRecord record, List<String> correctedNotes) {
        return pass(record, 8, correctedNotes);
    }

    public ChainReport pass(ChainRecord record, int maxSteps, List<String> correctedNotes) {
        return chain.run(run(maxSteps), record, correctedNotes);
    }

    public Run run(int maxSteps) {
        return new Run("run-1", 1.00, maxSteps);
    }

    public int calls() {
        return model.received().size();
    }

    /** What the model was last told in its n-th call, counted from 1. */
    public String lastMessage(int call) {
        List<Message> messages = model.received().get(call - 1).messages();
        return messages.getLast().content();
    }

    /** A writer without ideas of its own: it repeats the maker and the year it was given, true or not. */
    public static ModelResponse echo(ModelRequest request) {
        Matcher given = FACTS.matcher(request.messages().get(1).content());
        return ScriptedModel.reply(given.find()
                ? "Made by %s in %s.".formatted(given.group(1), given.group(2)) : "(no facts in this request)");
    }
}
