package shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A tiny test runner (no build tool, no network): every test registers a name and a body. Run all, or only the
 * tests whose name starts with a prefix:  java shop.Tests checkout.
 */
public final class Tests {

    private record Case(String name, Runnable body) { }

    private static final List<Case> CASES = new ArrayList<>();

    static void test(String name, Runnable body) {
        CASES.add(new Case(name, body));
    }

    static void expect(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError("expected <" + expected + "> but was <" + actual + ">");
        }
    }

    public static void main(String[] args) throws java.io.IOException {
        // A harness that verifies a fix sends a one-time token on standard input and trusts only result lines that
        // carry it. Read it first, before any shop class loads: code under test never sees it. Without input
        // (a normal run) there is no token and the lines are unchanged.
        String token = new java.io.BufferedReader(new java.io.InputStreamReader(System.in)).readLine();
        String tag = token == null || token.isBlank() ? "" : token.strip() + " ";
        // Results go to file descriptor 1 through a stream made here, never through System.out: code under test can
        // replace System.out with a filter that edits lines (FAIL into PASS, token and all), but it can't reach this
        // stream. Found by a security review of the token.
        java.io.PrintStream results = new java.io.PrintStream(
                new java.io.FileOutputStream(java.io.FileDescriptor.out), true, java.nio.charset.StandardCharsets.UTF_8);
        String prefix = args.length > 0 ? args[0] : "";
        CheckoutTests.register();
        MoneyTests.register();
        ReceiptTests.register();
        int passed = 0;
        int failed = 0;
        for (Case c : CASES) {
            if (!c.name().startsWith(prefix)) {
                continue;
            }
            try {
                c.body().run();
                passed++;
                results.println(tag + "PASS " + c.name());
            } catch (Throwable t) {
                failed++;
                results.println(tag + "FAIL " + c.name() + ": " + t.getMessage());
            }
        }
        results.println(tag + passed + " passed, " + failed + " failed");
        System.exit(failed == 0 && passed > 0 ? 0 : 1);
    }
}
