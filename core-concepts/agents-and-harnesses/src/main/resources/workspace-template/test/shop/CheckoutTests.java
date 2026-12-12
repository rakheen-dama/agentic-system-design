package shop;

import static shop.Tests.expect;
import static shop.Tests.test;

final class CheckoutTests {

    static void register() {
        Checkout checkout = new Checkout();
        test("checkout.no_code", () ->
                expect("100.00", checkout.total(new Basket().add("kettle", "100.00", "1"), null).toPlainString()));
        test("checkout.small_order_pays_shipping", () ->
                expect("24.99", checkout.total(new Basket().add("mug", "20.00", "1"), null).toPlainString()));
        test("checkout.discount_save10", () ->
                expect("90.00", checkout.total(new Basket().add("kettle", "100.00", "1"), "SAVE10").toPlainString()));
        test("checkout.unknown_code", () ->
                expect("100.00", checkout.total(new Basket().add("kettle", "100.00", "1"), "BOGUS").toPlainString()));
        test("checkout.free_shipping_at_threshold", () ->
                expect("50.00", checkout.total(new Basket().add("teapot", "50.00", "1"), null).toPlainString()));
    }
}
