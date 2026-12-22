package com.agenticsystemdesign.resourceawareoptimization.orders;

/** One line as the model read it. Code turns boxes into units and units into money, never the model. */
public record OrderLine(Product product, int quantity, SoldAs soldAs) {

    public enum SoldAs { SINGLE, BOX }

    public int units() {
        return soldAs == SoldAs.BOX ? quantity * product.boxSize() : quantity;
    }

    public long pence() {
        return (long) units() * product.pence();
    }

    /** "20 gel pens", "10 A4 notebooks (ruled)", "1 box of sticky note pads". */
    public String text() {
        String[] name = product.label().split(", ");
        boolean box = soldAs == SoldAs.BOX;
        return quantity + (box ? quantity == 1 ? " box of " : " boxes of " : " ") + name[0]
                + (box || quantity != 1 ? "s" : "") + (name.length > 1 ? " (" + name[1] + ")" : "");
    }
}
