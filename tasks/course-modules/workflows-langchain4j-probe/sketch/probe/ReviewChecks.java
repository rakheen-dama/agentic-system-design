package com.agenticsystemdesign.workflows.parallel;
import com.agenticsystemdesign.workflows.*;
import com.agenticsystemdesign.workflows.metered.*;
import java.nio.file.*; import java.time.Duration; import java.util.*; import java.util.concurrent.*;
class ReviewChecks {
    static final String NONE = "{\"findings\":[]}";
    public static void main(String[] a) throws Exception { String contract = Files.readString(Path.of("contract.md")); try (Stub s = new Stub(x -> Stub.says(NONE))) {
        Run run = P.run(); var r = ReviewGraph.run(P.model(run, s.url()), contract); P.check("C4 all came back: complete", r.text().equals("Review complete. 0 problem(s) found") && run.totals().calls() == 5, r);
        s.answer = x -> x.contains("## Termination") ? Stub.fails(400) : Stub.says(NONE); r = ReviewGraph.run(P.model(P.run(), s.url()), contract);
        P.check("C4 a section that didn't come back is named", r.text().startsWith("INCOMPLETE: 4 of 5") && r.text().contains("Termination: FAILED"), r.text());
        System.out.println("      " + r.text());
        for (String x : List.of("I couldn't read it. Expected form: " + NONE, NONE + " but clause 1.2 is unfair", "null", "{\"findings\":null}", "[{}]", "{\"findings\":[{}]}", "{\"findings\":[{\"clause\":\"9.9\",\"problem\":\"p\",\"severity\":\"HIGH\"}]}", "", "{\"findings\":[null]}")) {
            s.answer = q -> q.contains("## Fees") ? Stub.says(x) : Stub.says(NONE); r = ReviewGraph.run(P.model(P.run(), s.url()), contract); P.check("H section says " + (x.isEmpty() ? "nothing" : x), r.notReviewed().size() == 1, r); }
        s.answer = q -> Stub.says(NONE, "stop", 100); s.got.clear(); run = new Run("b", 0.0011, 20, Duration.ofSeconds(9)); r = ReviewGraph.run(P.model(run, s.url()), contract);
        P.check("C6 five branches share one budget; the refused ones are named", s.got.size() == run.totals().calls() && s.got.size() < 5 && r.notReviewed().size() == 5 - s.got.size() && run.totals().costUsd() <= 0.0011 && run.totals().inFlightUsd() < 1e-12, r + " sent " + s.got.size() + run.totals()); System.out.println("      sent " + s.got.size() + ", " + r.text());
        Set<String> hungUp = ConcurrentHashMap.newKeySet(); String url = P.hangs("## Data protection", NONE, hungUp); run = P.run();
        long t = System.nanoTime(); var m = new MeteredModel(P.ollama(url), run, new MeteredModel.Price(0.1, 0.5), Duration.ofMillis(1200)); r = ReviewGraph.run(m, contract); long ms = (System.nanoTime() - t) / 1_000_000; Thread.sleep(200);
        P.check("C5 headers and then nothing: named after the call's time, hung up, settled", ms < 2500 && r.notReviewed().size() == 1 && hungUp.size() == 1 && run.totals().inFlightUsd() < 1e-12, r + " " + ms + hungUp); System.out.println("      " + ms + " ms, " + r.text());
        url = P.hangs("contract", NONE, hungUp); run = new Run("t", 1, 20, Duration.ofMillis(1500)); t = System.nanoTime(); r = ReviewGraph.run(new MeteredModel(P.ollama(url), run, new MeteredModel.Price(0.1, 0.5), Duration.ofSeconds(1)), contract); ms = (System.nanoTime() - t) / 1_000_000;
        P.check("H all five hang, 1 s a call, 1.5 s the run: over at the run's time", ms < 1900 && r.notReviewed().size() == 5, r + " " + ms); System.out.println("      " + ms + " ms, " + run.totals().calls() + " calls, " + r.text());
        s.answer = q -> Stub.says(NONE, "stop", 400); s.got.clear(); Run left = P.run(); String[] end = {""}; Thread caller = Thread.ofPlatform().start(() -> { try { end[0] = ReviewGraph.run(P.model(left, s.url()), contract).text(); } catch (RuntimeException e) { end[0] = "THROWS " + e.getClass().getSimpleName(); } }); Thread.sleep(150); caller.interrupt(); caller.join(); int sent = s.got.size(); Thread.sleep(900);
        P.check("H the caller leaves: no further section is sent", sent == 3 && s.got.size() == 3 && left.totals().inFlightUsd() < 1e-12, sent + " then " + s.got.size() + " " + left.totals()); System.out.println("      it ended with: " + end[0]);
        s.answer = q -> Stub.says(NONE); int before = Thread.activeCount(); for (int i = 0; i < 200; i++) ReviewGraph.run(P.model(P.run(), s.url()), contract); P.check("H 200 runs leave no thread behind", Thread.activeCount() <= before, before + " -> " + Thread.activeCount());
        s.answer = q -> Stub.says(NONE, "stop", 200); List<Long> took = new CopyOnWriteArrayList<>(); try (var ten = Executors.newFixedThreadPool(10)) { for (int i = 0; i < 10; i++) ten.submit(() -> { long t0 = System.nanoTime(); ReviewGraph.run(P.model(P.run(), s.url()), contract); took.add((System.nanoTime() - t0) / 1_000_000); }); }
        P.check("H ten reviews at once take as long as one", Collections.max(took) < 900, took); System.out.println("      " + took + " ms");
        // the documented form
        s.answer = x -> x.contains("## Termination") ? Stub.fails(500) : Stub.says(NONE); s.got.clear(); run = P.run(); var sections = Section.of(contract);
        try (var three = Executors.newFixedThreadPool(3)) { System.out.println("documented: " + DocumentedReview.build(P.model(run, s.url()).as("r", 400, 0.0), three).all(sections, "p")); } catch (RuntimeException e) { System.out.println("documented, one server error: " + e.getClass().getSimpleName() + ", " + s.got.size() + " sent, paid $" + run.totals().costUsd() + ", " + run.trace().stream().filter(x -> x.get("outcome").equals("OK")).count() + " sections read, nothing comes back"); }
    } }
}
