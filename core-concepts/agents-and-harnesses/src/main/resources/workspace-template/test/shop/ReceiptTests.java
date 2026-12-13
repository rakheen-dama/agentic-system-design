package shop;

import static shop.Tests.test;

final class ReceiptTests {

    static void register() {
        test("receipt.line_matches_charge", "coffee beans  6.50", () -> {
            Basket basket = new Basket().add("coffee beans", "12.99", "0.5");
            return Receipt.render(basket, new Checkout().total(basket, null)).lines().findFirst().orElseThrow();
        });
    }
}
