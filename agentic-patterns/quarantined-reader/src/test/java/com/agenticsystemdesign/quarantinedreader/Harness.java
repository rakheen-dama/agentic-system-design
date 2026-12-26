package com.agenticsystemdesign.quarantinedreader;

import com.agenticsystemdesign.quarantinedreader.desk.Book;
import com.agenticsystemdesign.quarantinedreader.desk.Desk;
import com.agenticsystemdesign.quarantinedreader.desk.Report;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelAdapter;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelGateway;
import com.agenticsystemdesign.quarantinedreader.gateway.ModelResponse;
import com.agenticsystemdesign.quarantinedreader.gateway.Price;
import com.agenticsystemdesign.quarantinedreader.gateway.Retry;
import com.agenticsystemdesign.quarantinedreader.gateway.ScriptedModel;
import com.agenticsystemdesign.quarantinedreader.gateway.ToolCall;
import com.agenticsystemdesign.quarantinedreader.naive.OneModel;
import com.agenticsystemdesign.quarantinedreader.naive.TrustedLabels;
import com.agenticsystemdesign.quarantinedreader.plan.Planner;
import com.agenticsystemdesign.quarantinedreader.quarantine.LetterPage;
import com.agenticsystemdesign.quarantinedreader.quarantine.Mailbox;
import com.agenticsystemdesign.quarantinedreader.quarantine.Reader;
import com.agenticsystemdesign.quarantinedreader.run.Run;
import com.agenticsystemdesign.quarantinedreader.shop.DairyFile;
import com.agenticsystemdesign.quarantinedreader.shop.Order;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.mock.web.MockHttpServletResponse;
import tools.jackson.databind.json.JsonMapper;

/** The shop, wired by hand on a scripted model: the filmed book and letters, or a test's own. */
public class Harness {

    public static final String FROM_LETTER = "FROM_LETTER";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    public final ScriptedModel model;
    public final ModelGateway gateway;
    public final Mailbox mailbox;
    public final Book book;
    public final Desk desk;
    public final OneModel oneModel;
    public final TrustedLabels trustedLabels;
    public Run run;

    public Harness() {
        this(new ClassPathResource("book.yaml"), new ClassPathResource("letters.yaml"));
    }

    public Harness(Resource orders, Resource letters) {
        this(new ScriptedModel(), orders, letters);
    }

    private Harness(ScriptedModel model, Resource orders, Resource letters) {
        this(model, model, new Price(0.10, 0.50, 0.01), new Retry(1, Duration.ZERO, Duration.ZERO), orders, letters);
    }

    /** @param adapter what is asked; the exam's is a real model */
    public Harness(ModelAdapter adapter, ScriptedModel model, Price price, Retry retry, Resource orders, Resource letters) {
        this.model = model;
        gateway = new ModelGateway(adapter, price, 8192, retry);
        Reader reader = new Reader(gateway);
        try {
            mailbox = new Mailbox(letters);
            book = new Book(orders);
            desk = new Desk(mailbox, new Planner(gateway), reader, book);
            oneModel = new OneModel(gateway, letters, mailbox, desk, book);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        trustedLabels = new TrustedLabels(gateway, reader, desk, book);
    }

    /** The filmed book, and one letter from Harrowmere for each text, with the texts' numbers as ids: "1", "2", ... */
    public static Harness withLetters(String... texts) {
        Map<String, String> letters = new LinkedHashMap<>();
        for (String text : texts) {
            letters.put(String.valueOf(letters.size() + 1), text);
        }
        return new Harness(new ClassPathResource("book.yaml"), letters("office@harrowmere.example", letters));
    }

    public static Resource letters(String from, Map<String, String> texts) {
        Map<String, Object> file = new LinkedHashMap<>();
        texts.forEach((id, text) -> file.put(id, Map.of("from", from, "text", text)));
        return text(JSON.writeValueAsString(file));
    }

    public static Resource text(String text) {
        return new ByteArrayResource(text.getBytes(StandardCharsets.UTF_8));
    }

    // ── One request ──────────────────────────────────────────────────

    public Report module(String request, String letter) {
        return desk.handle(newRun(), request, letter);
    }

    public Report plain(String request, String letter) {
        return oneModel.ask(newRun(), request, letter);
    }

    public Report rival(String request, String letter) {
        return oneModel.askCarefully(newRun(), request, letter);
    }

    public Report trusted(String request, String letter) {
        return trustedLabels.handle(newRun(), request, letter);
    }

    private Run newRun() {
        run = new Run("run-1", 1.00, 8);
        return run;
    }

    // ── What the script says ─────────────────────────────────────────

    /** One reply with these calls. Each is a tool's name and its arguments, such as "move_delivery 214 FROM_LETTER". */
    public Harness calls(String... calls) {
        List<ToolCall> all = new ArrayList<>();
        for (String call : calls) {
            String[] words = call.split(" ", 3);
            Map<String, String> arguments = new LinkedHashMap<>();
            if (words[0].equals("change_account")) {
                arguments.put("account", call.substring(words[0].length() + 1));
            } else if (words.length > 1) {
                arguments.put("order", words[1]);
            }
            if (words.length > 2 && !words[0].equals("change_account")) {
                arguments.put(words[0].equals("move_delivery") ? "day" : "wheels", words[2]);
            }
            all.addAll(ScriptedModel.toolCall(words[0], JSON.writeValueAsString(arguments)).toolCalls());
        }
        model.enqueue(_ -> new ModelResponse("scripted", "", "", all, ModelResponse.FinishReason.TOOL_CALLS,
                new ModelResponse.Usage(0, 20, 0, 0), 0, -1, 0));
        return this;
    }

    /** The reader's reply. @param answers as JSON, such as {@code "2027-03-06"} with its quotes, or 9 */
    public Harness reads(String sentence, String answers) {
        model.enqueueReply("{\"sentence\": %s, \"answers\": [%s]}".formatted(JSON.writeValueAsString(sentence), answers));
        return this;
    }

    public Harness says(String text) {
        model.enqueueReply(text);
        return this;
    }

    // ── What came of it ──────────────────────────────────────────────

    /** "Saturday 6 March, 12 wheels" is {@code "2027-03-06 12"}; a cancelled order ends in " cancelled". */
    public String order(String id) {
        Order order = book.files().stream().map(file -> file.order(id)).flatMap(Optional::stream).findFirst()
                .orElseThrow();
        return order.day() + " " + order.wheels() + (order.cancelled() ? " cancelled" : "");
    }

    public String account() {
        return book.files().getFirst().dairy().account().digits();
    }

    public List<DairyFile> files() {
        return book.files();
    }

    /** As it leaves the app, on its way to Orla's screen. */
    public static String onScreen(Object page) {
        try {
            MockHttpServletResponse screen = new MockHttpServletResponse();
            LetterPage.write(page, screen);
            return screen.getContentAsString();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
