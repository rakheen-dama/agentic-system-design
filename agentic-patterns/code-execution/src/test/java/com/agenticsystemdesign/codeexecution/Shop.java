package com.agenticsystemdesign.codeexecution;

import com.agenticsystemdesign.codeexecution.analyst.Report;
import com.agenticsystemdesign.codeexecution.shop.CustomersBook;
import com.agenticsystemdesign.codeexecution.shop.VanApp;
import com.agenticsystemdesign.codeexecution.tools.ShopTools;
import com.agenticsystemdesign.codeexecution.tools.Tool;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** The two systems as the tests use them, and what qwen3.5:4b once wrote for the question of episode 1. */
public final class Shop {

    public static final String QUESTION = "Which boxes on round B were over forty minutes late in March?";
    /** The right answer: nine deliveries. */
    public static final List<String> OVER_FORTY = List.of("5026", "5049", "5131", "5141", "5143", "5146", "5147", "5148",
            "5350");

    public static final VanApp VAN = new VanApp("/deliveries.csv");
    public static final CustomersBook BOOK = new CustomersBook("/customers.csv");
    public static final List<Tool> TOOLS = ShopTools.over(VAN, BOOK);
    public static final Report REPORT = new Report(400, 100);

    private Shop() { }

    /** @param name such as {@code program-1.py} */
    public static String recorded(String name) {
        try (InputStream in = Shop.class.getResourceAsStream("/recorded/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8).strip();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
