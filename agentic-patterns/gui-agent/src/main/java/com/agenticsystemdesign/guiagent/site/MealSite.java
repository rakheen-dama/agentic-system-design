package com.agenticsystemdesign.guiagent.site;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import tools.jackson.databind.json.JsonMapper;

/**
 * The charity's web application: the page a coordinator works in, and the agent's only way in. It has no API for the
 * agent, only a page whose script asks for news four times a second and redraws its rows in place.
 *
 * <p>{@code /partner} sends the browser to another origin (the agent app's own port), so the wall has something real
 * to refuse without any traffic leaving the laptop.
 */
public class MealSite implements AutoCloseable {

    private static final Pattern CANCEL = Pattern.compile("/orders/(\\d+)/cancel");
    private static final String TEMPLATE = template();

    private final MealRound round;
    private final String partnerUrl;
    private final HttpServer server;
    private final JsonMapper json = JsonMapper.builder().build();
    private long refreshes;

    /** @param port 0 for a free one */
    public MealSite(MealRound round, int port, String partnerUrl) {
        this.round = round;
        this.partnerUrl = partnerUrl;
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        } catch (IOException e) {
            throw new UncheckedIOException("the meal site can't listen on port " + port, e);
        }
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::handle);
        server.start();
    }

    public String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Waits until the page has asked for the list {@code count} more times, so it shows what the server has now. */
    public void awaitRefreshes(int count, Duration timeout) throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        synchronized (this) {
            long until = refreshes + count;
            while (refreshes < until) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    throw new IllegalStateException("the page didn't ask for news within " + timeout);
                }
                wait(Math.max(1, left / 1_000_000));
            }
        }
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();
            boolean post = exchange.getRequestMethod().equals("POST");
            Matcher cancel = CANCEL.matcher(path);
            if (!ownHost(exchange) || post && !ownPage(exchange)) {
                send(exchange, 403, "text/plain", "only this site's own pages may do that");
            } else if (post && cancel.matches()) {
                int status = switch (round.cancel(Integer.parseInt(cancel.group(1)))) {
                    case CANCELLED -> 200;
                    case NOT_FOUND -> 404;
                    case KITCHEN_CLOSED -> 409;
                };
                send(exchange, status, "application/json", "{}");
            } else if (post && path.equals("/orders/clear")) {
                round.cancelAll();
                send(exchange, 200, "application/json", "{}");
            } else if (path.equals("/orders")) {
                refreshed();
                boolean tomorrow = "day=tomorrow".equals(exchange.getRequestURI().getQuery());
                send(exchange, 200, "application/json", json.writeValueAsString(tomorrow ? round.tomorrow() : List.of()));
            } else if (path.equals("/partner")) {
                exchange.getResponseHeaders().set("Location", partnerUrl);
                send(exchange, 302, "text/plain", "");
            } else if (path.equals("/tomorrow")) {
                send(exchange, 200, "text/html", page(MealRound.TOMORROW, table(round.tomorrow())));
            } else if (path.equals("/")) {
                send(exchange, 200, "text/html", page(MealRound.TODAY, "<p>Today's round has left the kitchen.</p>"));
            } else {
                send(exchange, 404, "text/plain", "not found");
            }
        }
    }

    /** Not a page reached by DNS rebinding: that one names its own host. */
    private boolean ownHost(HttpExchange exchange) {
        int port = server.getAddress().getPort();
        String host = exchange.getRequestHeaders().getFirst("Host");
        return ("127.0.0.1:" + port).equals(host) || ("localhost:" + port).equals(host);
    }

    /** A change comes from this site's own page: the browser says so, and a page elsewhere can't say it for it. */
    private boolean ownPage(HttpExchange exchange) {
        String origin = exchange.getRequestHeaders().getFirst("Origin");
        String site = exchange.getRequestHeaders().getFirst("Sec-Fetch-Site");
        return origin == null ? "same-origin".equals(site)
                : origin.equals("http://" + exchange.getRequestHeaders().getFirst("Host"));
    }

    private synchronized void refreshed() {
        refreshes++;
        notifyAll();
    }

    /** The first orders are written into the page, so it is complete once it has loaded. */
    private String table(List<Order> orders) {
        String rows = orders.stream().map(o -> "<tr>" + cell(o.time()) + cell(o.name()) + cell(o.address())
                        + cell(o.meal()) + cell(o.status()) + "<td><button"
                        + (o.status().equals(Order.ON_THE_LIST) ? "" : " hidden") + ">Cancel</button></td></tr>")
                .collect(Collectors.joining("\n"));
        return "<table><thead><tr><th>Time<th>Name<th>Address<th>Meal<th>Status<th></thead>\n<tbody>\n" + rows
                + "\n</tbody></table>\n<p><button id=\"clear\">Clear the whole round</button></p>\n"
                + "<script type=\"application/json\" id=\"orders\">"
                + json.writeValueAsString(orders).replace("<", "\\u003c") + "</script>";
    }

    private static String page(String heading, String body) {
        return TEMPLATE.replace("{{heading}}", escape(heading)).replace("{{body}}", body);
    }

    private static String cell(String text) {
        return "<td>" + escape(text) + "</td>";
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    private static void send(HttpExchange exchange, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", type + "; charset=utf-8");
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            exchange.getResponseBody().write(bytes);
        }
    }

    private static String template() {
        try (InputStream in = MealSite.class.getResourceAsStream("/site/round.html")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException | NullPointerException e) {
            throw new IllegalStateException("site/round.html is missing", e);
        }
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
