package com.agenticsystemdesign.a2a.caterer.kitchen;

import java.util.List;

/** @param contains the allergens the kitchen declares, in the words its card documents */
public record Dish(String id, String name, boolean vegan, List<String> contains) { }
