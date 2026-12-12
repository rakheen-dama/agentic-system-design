package shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A tiny test runner (no build tool, no network). Every test is a name, the value it expects, and the code that
 * computes the actual value. Run all, or only the tests whose name starts with a prefix: java shop.Tests checkout.
 */
public final class Tests {

    private record Case(String name, Object expected, Supplier<Object> actual) { }

    private static final List<Case> CASES = new ArrayList<>();

    static void test(String name, Object expected, Supplier<Object> actual) {
        CASES.add(new Case(name, expected, actual));
    }

    public static void main(String[] args) {
        CheckoutTests.register();
        MoneyTests.register();
        ReceiptTests.register();
        String prefix = args.length > 0 ? args[0] : "";
        int passed = 0;
        int failed = 0;
        for (Case c : CASES) {
            if (!c.name().startsWith(prefix)) {
                continue;
            }
            try {
                Object actual = c.actual().get();
                if (Objects.equals(c.expected(), actual)) {
                    passed++;
                    System.out.println("PASS " + c.name());
                } else {
                    failed++;
                    System.out.println("FAIL " + c.name() + ": expected <" + c.expected() + "> but was <" + actual + ">");
                }
            } catch (Throwable t) {
                failed++;
                System.out.println("FAIL " + c.name() + ": " + t);
            }
        }
        System.out.println(passed + " passed, " + failed + " failed");
        System.exit(failed == 0 && passed > 0 ? 0 : 1);
    }
}
