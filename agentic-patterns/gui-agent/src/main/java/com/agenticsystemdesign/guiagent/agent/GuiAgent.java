package com.agenticsystemdesign.guiagent.agent;

import com.agenticsystemdesign.guiagent.agent.Approvals.Held;
import com.agenticsystemdesign.guiagent.agent.SiteRules.Ask;
import com.agenticsystemdesign.guiagent.agent.SiteRules.Free;
import com.agenticsystemdesign.guiagent.agent.SiteRules.Never;
import com.agenticsystemdesign.guiagent.agent.TaskReply.Kind;
import com.agenticsystemdesign.guiagent.browser.Browser;
import com.agenticsystemdesign.guiagent.browser.BrowserException;
import com.agenticsystemdesign.guiagent.browser.Browsers;
import com.agenticsystemdesign.guiagent.browser.Element;
import com.agenticsystemdesign.guiagent.browser.Look;
import com.agenticsystemdesign.guiagent.browser.Verdict;
import com.agenticsystemdesign.guiagent.gateway.Message;
import com.agenticsystemdesign.guiagent.gateway.ModelException;
import com.agenticsystemdesign.guiagent.gateway.ModelGateway;
import com.agenticsystemdesign.guiagent.gateway.ModelRequest;
import com.agenticsystemdesign.guiagent.gateway.ModelResponse;
import com.agenticsystemdesign.guiagent.gateway.ModelResponse.FinishReason;
import com.agenticsystemdesign.guiagent.gateway.ToolCall;
import com.agenticsystemdesign.guiagent.run.LimitException;
import com.agenticsystemdesign.guiagent.run.Run;
import com.agenticsystemdesign.guiagent.run.Runs;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The agent loop: look, let the model press one number, look again, until it answers or a press needs a person. The
 * model only ever names a number from the page it was just shown; code decides what that number may do
 * ({@link SiteRules}), a person approves a press that can't be undone ({@link Approvals}), the press itself is checked
 * in the page ({@link SafePress}), and "done" is only said from a freshly loaded page ({@link Proof}).
 *
 * <p>{@code checks: false} is the demo's side without the pattern, and changes two things only: presses are plain
 * Playwright clicks, and after an approved press the model reads the page and its sentence is the report.
 */
public class GuiAgent {

    static final int MAX_ERRORS = 3;
    static final Duration SETTLE = Duration.ofMillis(500);

    private final ModelGateway gateway;
    private final Runs runs;
    private final Browsers browsers;
    private final String site;
    private final SiteRules rules;
    private final SafePress safePress;
    private final Proof proof;
    private final Approvals approvals;

    public GuiAgent(ModelGateway gateway, Runs runs, Browsers browsers, String site, SiteRules rules,
                    SafePress safePress, Proof proof, Approvals approvals) {
        this.gateway = gateway;
        this.runs = runs;
        this.browsers = browsers;
        this.site = site;
        this.rules = rules;
        this.safePress = safePress;
        this.proof = proof;
        this.approvals = approvals;
    }

    public TaskReply start(String request, boolean checks, Double budgetUsd) {
        Run run = runs.start(budgetUsd, null);
        run.record("TASK", Map.of("request", request, "checks", checks));
        Browser browser = null;
        try {
            browser = browsers.start(run.id());
            browser.open(site + "/");
            Look look = Looks.take(run, browser);
            List<Message> conversation = new ArrayList<>(List.of(Message.system(PagePrompt.SYSTEM),
                    Message.user(PagePrompt.request(request, look))));
            return loop(run, browser, look, conversation, checks, false); // closes the browser unless a card waits
        } catch (BrowserException e) { // starting, opening or the first look: nothing was pressed
            if (browser != null) {
                browser.close();
            }
            return stop(run, e.getMessage(), false);
        }
    }

    /** A person's decision on a card. Empty when the card was used, has expired or never existed. */
    public Optional<TaskReply> decide(String cardId, boolean approve) {
        return approvals.take(cardId).map(held -> {
            held.run().record("DECISION", Map.of("card", cardId, "approve", approve));
            return approve && !held.checks() ? goOn(held) : decide(held, approve);
        });
    }

    private TaskReply decide(Held held, boolean approve) {
        Run run = held.run();
        try (Browser browser = held.browser()) {
            if (!approve) {
                return TaskReply.of(run, Kind.DECLINED, "Nothing was pressed.");
            }
            SafePress.Result press = safePress.press(run, browser, held.look(), held.element(), true);
            if (!press.mayHaveLanded()) {
                return TaskReply.of(run, Kind.REFUSED,
                        "Nothing was pressed: no row reads as the one you approved any more. Please ask again.");
            }
            return proof.of(run, browser, press.look(), press.element(), held.rowAfter())
                    .map(row -> TaskReply.of(run, Kind.DONE, "Done. The page shows: \"" + row + "\"."))
                    .orElseGet(() -> unproven(run, press.verdict() == Verdict.PRESSED
                            ? "The button was pressed, but a fresh page doesn't show that this row changed."
                            : "The button may have been pressed; I can't tell, and a fresh page doesn't settle it."));
        } catch (BrowserException e) { // only from a look after a refused press: nothing can have landed
            return TaskReply.of(run, Kind.STOPPED, "I had to stop: " + e.getMessage() + ". Nothing was pressed.");
        }
    }

    /** Without the pattern: press as Playwright would, show the model the page, and let it carry on and report. */
    private TaskReply goOn(Held held) {
        Run run = held.run();
        Browser browser = held.browser();
        List<Message> conversation = new ArrayList<>(held.conversation());
        Look look;
        try {
            var pressed = browser.press(held.element().number(), false);
            run.record("PRESS", Map.of("number", held.element().number(), "verdict", pressed.verdict().name(),
                    "detail", pressed.detail(), "guarded", false));
            Thread.sleep(SETTLE); // the site cancels with a request of its own, and redraws when it has answered
            look = Looks.take(run, browser);
        } catch (BrowserException | InterruptedException e) {
            browser.close();
            return unproven(run, "I had to stop after the press: " + e.getMessage() + ".");
        }
        conversation.add(Message.toolResult(held.call(), PagePrompt.pressed(held.element(), look)));
        return loop(run, browser, look, conversation, false, true);
    }

    /**
     * Asks the model for the next press until it answers in words or a press needs a card. Closes the browser on every
     * way out but a card.
     *
     * @param listedPressed whether a listed button may have been pressed in this run: then a stop is UNPROVEN
     */
    private TaskReply loop(Run run, Browser browser, Look look, List<Message> conversation, boolean checks,
                           boolean listedPressed) {
        boolean held = false;
        int errors = 0;
        try {
            while (true) {
                ModelResponse reply;
                try {
                    reply = gateway.complete(run, new ModelRequest("agent", conversation,
                            List.of(PagePrompt.PRESS), 200, false, null, 0.0));
                } catch (ModelException e) {
                    if (e.kind() != ModelException.Kind.MALFORMED_TOOL_CALL) {
                        throw e;
                    }
                    // A 4B model garbles a call now and then: say so, and let it try again, as with a refused press.
                    conversation.add(Message.user("Error: your last press couldn't be read. Call press with the number"
                            + " of one link or button on the page."));
                    if (++errors >= MAX_ERRORS) {
                        return stop(run, MAX_ERRORS + " presses were refused or couldn't be read", listedPressed);
                    }
                    continue;
                }
                if (reply.finishReason() == FinishReason.LENGTH) {
                    return stop(run, "the agent's reply was cut off", listedPressed);
                }
                if (reply.toolCalls().isEmpty()) {
                    return TaskReply.of(run, Kind.ANSWERED, "The agent says: \"" + reply.content().strip() + "\""
                            + (checks ? " No order was changed." : ""));
                }
                ToolCall call = reply.toolCalls().getFirst(); // one press at a time; the others are dropped
                conversation.add(Message.assistant(reply.content(), List.of(call)));
                Optional<Element> chosen = number(call).flatMap(look::find);
                String error = null;
                if (chosen.isEmpty()) {
                    error = number(call).map(n -> "Error: there is no [" + n + "] on the page now.")
                            .orElse("Error: press needs the number of a link or button on the page.");
                } else {
                    Element element = chosen.get();
                    boolean twins = look.reading(element).size() > 1; // a card couldn't say which one
                    switch (rules.of(element)) {
                        case Never never -> error = "Error: \"" + element.name()
                                + "\" is not a button you may press. Nothing was pressed.";
                        case Ask ask when twins -> error = "Error: more than one row"
                                + " reads like that, so I can't tell them apart. Nothing was pressed.";
                        case Ask ask -> {
                            Card card = approvals.hold(run, browser, look, element, ask.rowAfter(), checks,
                                    conversation, call);
                            run.record("HOLD", Map.of("card", card.id(), "number", element.number(),
                                    "row", element.row()));
                            held = true;
                            return TaskReply.of(run, Kind.HELD, "This can't be undone. On the page \"" + card.page()
                                    + "\", press \"" + card.button() + "\" in the row \"" + card.row() + "\"?", card);
                        }
                        case Free free -> {
                            Look before = look;
                            SafePress.Result press = safePress.press(run, browser, look, element, checks);
                            look = press.verdict() == null ? press.look() : Looks.take(run, browser);
                            if (!onSite(look)) {
                                browser.open(before.url());
                                look = Looks.take(run, browser);
                                error = "Error: that link leads to a site you may not open. Nothing was loaded.\n"
                                        + "The page now:\n" + PagePrompt.page(look);
                            } else {
                                conversation.add(Message.toolResult(call, press.verdict() == null
                                        ? "Nothing was pressed: " + press.why() + ". The page now:\n"
                                        + PagePrompt.page(look) : PagePrompt.pressed(element, look)));
                            }
                        }
                    }
                }
                if (error != null) {
                    conversation.add(Message.toolResult(call, error));
                    if (++errors >= MAX_ERRORS) {
                        return stop(run, MAX_ERRORS + " presses were refused or couldn't be read", listedPressed);
                    }
                }
            }
        } catch (LimitException | ModelException | BrowserException e) {
            return stop(run, e.getMessage(), listedPressed);
        } finally {
            if (!held) {
                browser.close();
            }
        }
    }

    private boolean onSite(Look look) {
        URI page = URI.create(look.url());
        URI ours = URI.create(site);
        return Objects.equals(page.getScheme(), ours.getScheme()) && Objects.equals(page.getHost(), ours.getHost())
                && page.getPort() == ours.getPort();
    }

    private static TaskReply stop(Run run, String why, boolean listedPressed) {
        return listedPressed ? unproven(run, "I had to stop: " + why + ".")
                : TaskReply.of(run, Kind.STOPPED, "I had to stop: " + why + ". No order was changed.");
    }

    private static TaskReply unproven(Run run, String what) {
        return TaskReply.of(run, Kind.UNPROVEN, what
                + " Please look at the list yourself before anyone tries again. I won't press it again.");
    }

    /** The number the model wrote, as an integer or as digits in a string. */
    private static Optional<Integer> number(ToolCall call) {
        if (call.arguments() == null || !call.name().equals(PagePrompt.PRESS.name())) {
            return Optional.empty();
        }
        var n = call.arguments().path("number");
        if (n.isIntegralNumber() && n.canConvertToInt()) {
            return Optional.of(n.asInt());
        }
        return n.isString() && n.asString().strip().matches("\\d{1,9}")
                ? Optional.of(Integer.parseInt(n.asString().strip())) : Optional.empty();
    }
}
