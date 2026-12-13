package com.agenticsystemdesign.evals.seed;

/**
 * Loads one package's seed data (the shop, the eval set, the judge's human labels). Idempotent: seeding twice
 * changes nothing. {@link StartupSeeding} runs every seeder in {@link #order()} when the app starts; tests call
 * the ones they need.
 */
public interface Seeder {

    int order();

    void seed();
}
