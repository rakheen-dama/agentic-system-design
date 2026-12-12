package shop;

import static shop.Tests.expect;
import static shop.Tests.test;

final class ReceiptTests {

    static void register() {
        test("receipt.line_matches_charge", () -> {
            Basket basket = new Basket().add("coffee beans", "12.99", "0.5");
            String receipt = Receipt.render(basket, new Checkout().total(basket, null));
            expect("coffee beans  6.50", receipt.lines().findFirst().orElseThrow());
        });
    }
}
