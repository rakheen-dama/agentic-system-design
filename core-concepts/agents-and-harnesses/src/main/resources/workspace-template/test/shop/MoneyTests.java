package shop;

import static shop.Tests.expect;
import static shop.Tests.test;

import java.math.BigDecimal;

final class MoneyTests {

    static void register() {
        test("money.format_rounds_half_up", () -> expect("6.50", Money.format(new BigDecimal("6.495"))));
        // Every amount from 0.00 to 1.99 in cents prints as itself.
        for (int cents = 0; cents < 200; cents++) {
            BigDecimal amount = BigDecimal.valueOf(cents, 2);
            test("money.format_cents_" + cents, () -> expect(amount.toPlainString(), Money.format(amount)));
        }
    }
}
