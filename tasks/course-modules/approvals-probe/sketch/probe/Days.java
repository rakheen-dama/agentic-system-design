package com.agenticsystemdesign.approvals;

import static com.agenticsystemdesign.approvals.Scripted.*;
import static com.agenticsystemdesign.approvals.World.ORDER;
import dev.langchain4j.data.message.AiMessage;
import java.sql.Connection;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.IntStream;

/**
 * Random days at the box office, judged without the design's own rule. When the agent pays, a person must have said yes to this amount on a card,
 * looking at an order with exactly this much refunded, and that card must not have paid before. And what the cards say was refunded is what was.
 * The payments are read by a trigger in the database. Days <days> [seed]: page (which must fail), ours, by-hand.
 */
public class Days {
    record Paid(int before, int amount) { }
    record Seen(String card, String asks, int refunded, int version) { }
    static final ThreadLocal<Boolean> COUNTER = ThreadLocal.withInitial(() -> false);
    static final Map<String, List<Paid>> LOG = new ConcurrentHashMap<>();
    public static class Audit implements org.h2.api.Trigger {
        @Override public void fire(Connection c, Object[] old, Object[] now) throws java.sql.SQLException { int b = (Integer) old[4], n = (Integer) now[4]; if (n > b && !COUNTER.get()) LOG.get(c.getCatalog().toLowerCase()).add(new Paid(b, n - b)); }
    }
    static final Object[] SUMS = {1, 32, 32, 64, 64, 64, 128, 192, 193, -5, 64.5, "{\"amount\": \"64\"}"};
    static AiMessage turn(Random r) { return refund(IntStream.range(0, r.nextInt(5) == 0 ? 2 : 1).mapToObj(i -> SUMS[r.nextInt(SUMS.length)]).toArray()); }
    static Scripted model(Random r) { int n = r.nextInt(3), fail = r.nextInt(12); var t = IntStream.range(0, n).mapToObj(i -> turn(r)).toArray(AiMessage[]::new); return new Scripted(i -> { if (i == fail) throw new IllegalStateException("model down"); return i < n ? t[i] : AiMessage.from(LETTER); }); }
    static void colleague(World w, int pounds) { COUNTER.set(true); try { w.office.counter(ORDER, pounds); } finally { COUNTER.set(false); } }

    public static void main(String[] a) throws Exception {
        int days = Integer.parseInt(a[0]); long seed = a.length > 1 ? Long.parseLong(a[1]) : 1; boolean good = true; var pool = Executors.newCachedThreadPool(x -> { Thread t = new Thread(x); t.setDaemon(true); return t; });
        for (String form : new String[] {"page", "ours", "by-hand"}) { int paid = 0, wrong = 0, untrue = 0, clicks = 0, refused = 0, both = 0, races = 0, first = 0; Map<String, Integer> odd = new TreeMap<>(); String shown = "";
            for (int d = 0; d < days; d++) { Random r = new Random(seed * 1_000_003 + d); try (World w = new World()) { LOG.put("w" + World.n, Collections.synchronizedList(new ArrayList<>())); w.jdbc.sql("create trigger audit after update on orders for each row call '" + Audit.class.getName() + "'").update();
                boolean sneaky = r.nextInt(3) == 0; Random late = new Random(d); // the counter pays between the click and the till
                w.office = new BoxOffice(w.jdbc, w.tx, w.cards) { @Override public String refund(String o, int p, String c, int read) { if (sneaky && form.equals("ours") && late.nextInt(3) == 0) colleague(w, 32); return super.refund(o, p, c, read); } };
                List<Seen> seen = new ArrayList<>(), yes = Collections.synchronizedList(new ArrayList<>()); List<String> story = new ArrayList<>();
                for (int s = 0; s < 14; s++) { switch (r.nextInt(6)) {
                    case 0, 1 -> { try { w.write(form, ORDER, "x", World.metered(model(r))); } catch (RuntimeException e) { odd.merge(e.getClass().getSimpleName(), 1, Integer::sum); } }
                    case 2 -> { colleague(w, r.nextBoolean() ? 1 : 32); story.add("counter"); if (r.nextInt(12) == 0) { w.office.reset(); story.add("reset"); } }
                    default -> { if (seen.isEmpty()) break; Seen v = seen.get(r.nextInt(3) == 0 ? r.nextInt(seen.size()) : seen.size() - 1); int n = r.nextInt(4) == 0 ? 2 : 1; var gate = new CyclicBarrier(n); List<Future<String>> all = new ArrayList<>();
                        for (int k = 0; k < n; k++) { boolean y = r.nextInt(4) != 0; var m = model(r); clicks++; if (y) yes.add(v); all.add(pool.submit(() -> { gate.await(); try { w.click(new Decision(v.card(), y, v.version(), y ? null : "no"), World.metered(m)); return "counted"; } catch (Conflict e) { return "409"; } catch (RuntimeException e) { return e.getClass().getSimpleName(); } })); }
                        List<String> came = new ArrayList<>(); for (var f : all) came.add(f.get()); story.add(v + " -> " + came); refused += Collections.frequency(came, "409"); for (String c : came) if (!c.equals("409") && !c.equals("counted")) odd.merge(c, 1, Integer::sum);
                        if (n == 2) { if (Collections.frequency(came, "counted") == 2) both++; else { races++; if (came.getFirst().equals("counted")) first++; } } } }
                    for (var c : w.screen()) if (c.said() == null) seen.add(new Seen(c.card(), c.asks(), c.order().refunded(), c.version())); }
                var log = LOG.get("w" + World.n); Set<String> spent = new HashSet<>(); int sum = 0;
                for (Paid p : log) { paid++; sum += p.amount(); var ok = yes.stream().filter(v -> v.asks().matches(".*[=:\" ]" + p.amount() + "[\"}].*") && v.refunded() == p.before() && !spent.contains(v.card())).findFirst(); if (ok.isPresent()) spent.add(ok.get().card()); else { wrong++; if (shown.isEmpty() && !form.equals("page")) shown = "\n   day " + d + " " + p + "\n   " + String.join("\n   ", story); } }
                int told = w.jdbc.sql("select result from cards where result is not null").query(String.class).list().stream().flatMap(t -> java.util.regex.Pattern.compile("£(\\d+) was refunded\\.").matcher(t).results()).mapToInt(m -> Integer.parseInt(m.group(1))).sum(); if (told != sum) untrue++; } }
            System.out.println(form + ", " + days + " days: " + paid + " payments by the agent, " + wrong + " without a yes to what was read; " + clicks + " clicks, " + refused + " refused; two at once: both counted " + both + ", one or none " + races + " (the first thread " + first + "); days on which the cards said something else than was paid " + untrue + "; exceptions " + odd + shown);
            good &= form.equals("page") ? wrong > 0 : wrong == 0 && untrue == 0 && both == 0 && odd.isEmpty(); }
        System.out.println(good ? "all green" : "RED"); System.exit(good ? 0 : 1);
    }
}
