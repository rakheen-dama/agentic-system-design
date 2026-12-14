package com.agenticsystemdesign.personalassistant.support;

import com.agenticsystemdesign.personalassistant.broker.ActionKind;
import com.agenticsystemdesign.personalassistant.broker.ActionProposal;
import com.agenticsystemdesign.personalassistant.broker.ActionStatus;
import com.agenticsystemdesign.personalassistant.broker.ActionView;
import com.agenticsystemdesign.personalassistant.broker.ApprovalConflictException;
import com.agenticsystemdesign.personalassistant.broker.Broker;
import com.agenticsystemdesign.personalassistant.broker.BrokerActivities;
import com.agenticsystemdesign.personalassistant.broker.BrokerSession;
import com.agenticsystemdesign.personalassistant.broker.WebRequest;
import com.agenticsystemdesign.personalassistant.broker.WebResponse;
import com.agenticsystemdesign.personalassistant.world.World;
import java.net.URI;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.jdbc.core.simple.JdbcClient;
import tools.jackson.databind.json.JsonMapper;

/**
 * A stand-in for WP-A's broker, for WP-B's tests only: actions in a map, every move a compare-and-set under the
 * broker's lock, the world reached with the vault's credentials. Approval policy: everything awaits the user.
 * Integration replaces it with the real broker.
 */
public class FakeBroker implements Broker, BrokerActivities {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> ALLOWED = List.of("dine-finder.example", "trattoria-verde.example",
            "ember-oak.example", "lotus-leaf.example", "skylark-air.example");

    private record Action(String userId, ActionView view, Map<String, String> params, long order) { }

    private final Map<String, Action> actions = new ConcurrentHashMap<>();
    private final World world;
    private final JdbcClient control;

    public FakeBroker(World world, JdbcClient control) {
        this.world = world;
        this.control = control;
    }

    @Override
    public BrokerSession sessionFor(String userId) {
        return new Session(userId);
    }

    @Override
    public synchronized ActionView decide(String userId, String actionId, boolean approve, String bindingHash) {
        ActionView v = get(userId, actionId);
        if (v.status() != ActionStatus.AWAITING_APPROVAL || !v.bindingHash().equals(bindingHash)) {
            throw new ApprovalConflictException("action " + actionId + " is " + v.status());
        }
        return move(actionId, approve ? ActionStatus.APPROVED : ActionStatus.REJECTED, null);
    }

    @Override
    public List<ActionView> open(String userId) {
        return actions.values().stream().filter(a -> a.userId().equals(userId))
                .filter(a -> a.view().status() == ActionStatus.AWAITING_APPROVAL
                        || a.view().status() == ActionStatus.UNKNOWN)
                .sorted(Comparator.comparingLong(Action::order)).map(Action::view).toList();
    }

    @Override
    public ActionView get(String userId, String actionId) {
        Action a = actions.get(actionId);
        if (a == null || !a.userId().equals(userId)) {
            throw new IllegalArgumentException("no action " + actionId);
        }
        return a.view();
    }

    @Override
    public synchronized ActionView resolveUnknown(String userId, String actionId, boolean happened) {
        if (get(userId, actionId).status() != ActionStatus.UNKNOWN) {
            throw new ApprovalConflictException("not unknown");
        }
        return move(actionId, happened ? ActionStatus.DONE : ActionStatus.APPROVED, null);
    }

    @Override
    public ActionView execute(String actionId) {
        Action a;
        synchronized (this) {
            a = actions.get(actionId);
            if (a.view().status() != ActionStatus.APPROVED) {
                return a.view();
            }
            move(actionId, ActionStatus.EXECUTING, null);
        }
        Map<String, String> p = a.params();
        String result = switch (a.view().kind()) {
            case WEB_FORM -> {
                Map<String, String> form = new LinkedHashMap<>(p);
                String url = form.remove("url");
                var page = world.fetch("POST", url, form, secret(a.userId(), "site:" + URI.create(url).getHost()));
                yield page.html().replaceAll("<[^>]+>", " ").replaceAll("\\s+", " ").trim();
            }
            case SEND_EMAIL -> world.send(secret(a.userId(), "mail"),
                    new World.OutgoingMail(actionId, p.get("to"), p.get("subject"), p.get("body"))).messageId();
            case CREATE_EVENT -> world.createEvent(secret(a.userId(), "calendar"), new World.NewEvent(p.get("title"),
                    Instant.parse(p.get("start")), Instant.parse(p.get("end")), List.of()), actionId).eventId();
        };
        synchronized (this) {
            return move(actionId, ActionStatus.DONE, JSON.writeValueAsString(Map.of("result", result)));
        }
    }

    private synchronized ActionView hold(String userId, String taskId, String callId, ActionKind kind,
                                         Map<String, String> params) {
        var existing = actions.values().stream().filter(a -> a.view().taskId().equals(taskId)
                && a.view().callId().equals(callId)).findFirst();
        if (existing.isPresent()) {
            return existing.get().view();
        }
        String id = "act-" + UUID.randomUUID().toString().substring(0, 8);
        String paramsJson = JSON.writeValueAsString(params);
        String hash = UUID.nameUUIDFromBytes((kind + paramsJson).getBytes()).toString();
        var view = new ActionView(id, taskId, callId, kind, ActionStatus.AWAITING_APPROVAL, kind + " " + paramsJson,
                paramsJson, List.of(), hash, null);
        actions.put(id, new Action(userId, view, Map.copyOf(params), System.nanoTime()));
        return view;
    }

    private ActionView move(String actionId, ActionStatus to, String result) {
        Action a = actions.get(actionId);
        ActionView v = a.view();
        var moved = new ActionView(v.actionId(), v.taskId(), v.callId(), v.kind(), to, v.summary(), v.paramsJson(),
                v.warnings(), v.bindingHash(), result != null ? result : v.resultJson());
        actions.put(actionId, new Action(a.userId(), moved, a.params(), a.order()));
        return moved;
    }

    private String secret(String userId, String provider) {
        return control.sql("select secret from vault_credentials where user_id = :u and provider = :p")
                .param("u", userId).param("p", provider).query(String.class).single();
    }

    private final class Session implements BrokerSession {

        private final String userId;

        Session(String userId) {
            this.userId = userId;
        }

        @Override
        public String userId() {
            return userId;
        }

        @Override
        public List<World.CalendarEvent> calendarEvents(Instant from, Instant to) {
            return world.events(secret(userId, "calendar"), from, to);
        }

        @Override
        public List<World.Busy> freeBusy(String person, Instant from, Instant to) {
            return world.freeBusy(secret(userId, "calendar"), person, from, to);
        }

        @Override
        public WebResponse fetch(String taskId, String callId, WebRequest request) {
            String host = URI.create(request.url()).getHost();
            if (!ALLOWED.contains(host)) {
                return WebResponse.refused(request.url(), host + " is not on the allowlist");
            }
            if (!request.method().equals("GET")) {
                Map<String, String> params = new LinkedHashMap<>(request.form());
                params.put("url", request.url());
                return WebResponse.held(request.url(), hold(userId, taskId, callId, ActionKind.WEB_FORM, params));
            }
            var page = world.fetch("GET", request.url(), Map.of(), null);
            return WebResponse.page(request.url(), page.status(), page.html());
        }

        @Override
        public ActionView propose(ActionProposal p) {
            return hold(userId, p.taskId(), p.callId(), p.kind(), p.params());
        }

        @Override
        public ActionView status(String actionId) {
            return get(userId, actionId);
        }

        @Override
        public List<ActionView> voidPending(String taskId, String reason) {
            synchronized (FakeBroker.this) {
                return actions.values().stream().filter(a -> a.userId().equals(userId)
                                && a.view().taskId().equals(taskId)).map(a -> switch (a.view().status()) {
                            case AWAITING_APPROVAL, APPROVED -> move(a.view().actionId(), ActionStatus.VOIDED, null);
                            default -> a.view();
                        }).toList();
            }
        }
    }
}
