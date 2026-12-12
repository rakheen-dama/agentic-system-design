package shop;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A tiny test runner (no build tool, no network). Every test is a name, the value it expects, and the code that
 * computes the actual value.
 *
 *   java shop.Tests [prefix]        runs every test (or those whose name starts with prefix), PASS or FAIL each
 *   java shop.Tests --value NAME    prints only what test NAME computes, as one line: VALUE ... (or ERROR ...)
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
        if (args.length == 2 && args[0].equals("--value")) {
            printValues(args[1]);
            return;
        }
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

    /** The harness compares the value itself; this process never learns what it should be. */
    private static void printValues(String name) {
        for (Case c : CASES) {
            if (c.name().equals(name)) {
                try {
                    System.out.println("VALUE " + c.actual().get());
                } catch (Throwable t) {
                    System.out.println("ERROR " + t);
                }
            }
        }
    }
}
