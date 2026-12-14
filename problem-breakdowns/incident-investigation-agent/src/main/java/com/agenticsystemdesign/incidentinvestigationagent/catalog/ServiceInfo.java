package com.agenticsystemdesign.incidentinvestigationagent.catalog;

/**
 * One service in the catalog: its id (what tools take) and its name in each source system. The names differ on
 * purpose ({@code checkout-api} is Sentry project {@code storefront}, log stream {@code checkout}, repo
 * {@code commerce-backend}): the harness maps them, the model never guesses.
 */
public record ServiceInfo(String serviceId, String displayName, String sentryProject, String logStream, String repo,
                          String pipeline, String metricsJob, String ownerChannel) { }
