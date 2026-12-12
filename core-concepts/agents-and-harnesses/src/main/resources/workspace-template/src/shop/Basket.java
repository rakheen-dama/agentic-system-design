package shop;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** What the customer is buying: a unit price and a quantity per line (quantities can be weights, e.g. 0.5 kg). */
public final class Basket {

    public record Line(String name, BigDecimal unitPrice, BigDecimal quantity) {

        public BigDecimal amount() {
            return unitPrice.multiply(quantity);
        }
    }

    private final List<Line> lines = new ArrayList<>();

    public Basket add(String name, String unitPrice, String quantity) {
        lines.add(new Line(name, new BigDecimal(unitPrice), new BigDecimal(quantity)));
        return this;
    }

    public List<Line> lines() {
        return List.copyOf(lines);
    }

    public BigDecimal subtotal() {
        return lines.stream().map(Line::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
