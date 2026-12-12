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

    public static void main(String[] args) {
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
                System.out.println("PASS " + c.name());
            } catch (Throwable t) {
                failed++;
                System.out.println("FAIL " + c.name() + ": " + t.getMessage());
            }
        }
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 && passed > 0 ? 0 : 1);
    }
}
