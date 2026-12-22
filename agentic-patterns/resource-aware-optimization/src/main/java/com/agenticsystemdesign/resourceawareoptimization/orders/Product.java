package com.agenticsystemdesign.resourceawareoptimization.orders;

import java.util.Arrays;
import java.util.Optional;

/** What Quillfen Paper sells. The model gets the skus and names; prices and box sizes are code's business. */
public enum Product {
    A5_RULED("NB-A5R", "A5 notebook, ruled", 240, 10),
    A5_PLAIN("NB-A5P", "A5 notebook, plain", 240, 10),
    A4_RULED("NB-A4R", "A4 notebook, ruled", 360, 10),
    GEL_PEN("PN-GEL", "gel pen", 120, 12),
    BALLPOINT("PN-BAL", "ballpoint pen", 60, 20),
    HB_PENCIL("PC-HB", "HB pencil", 40, 12),
    HIGHLIGHTER("HL-YEL", "highlighter, yellow", 110, 4),
    STICKY_PAD("SN-PAD", "sticky note pad", 90, 6),
    RING_BINDER("RB-A4", "A4 ring binder", 280, 5),
    ENVELOPE("EN-C5", "C5 envelope", 15, 50);

    private final String sku;
    private final String label;
    private final int pence;
    private final int boxSize;

    Product(String sku, String label, int pence, int boxSize) {
        this.sku = sku;
        this.label = label;
        this.pence = pence;
        this.boxSize = boxSize;
    }

    public String sku() {
        return sku;
    }

    public String label() {
        return label;
    }

    /** The price of one unit. A box costs its units: no discount. */
    public int pence() {
        return pence;
    }

    public int boxSize() {
        return boxSize;
    }

    public static Optional<Product> bySku(String sku) {
        return Arrays.stream(values()).filter(product -> product.sku.equals(sku)).findFirst();
    }
}
