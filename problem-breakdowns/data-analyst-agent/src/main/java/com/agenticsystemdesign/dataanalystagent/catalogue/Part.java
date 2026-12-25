package com.agenticsystemdesign.dataanalystagent.catalogue;

import java.util.Optional;

/**
 * One sum that figures are made of: a column of one clean table, so it needs no join.
 *
 * @param table empty for the days on which a cinema was open, which are in no table
 */
public record Part(String name, Optional<String> table, String value) { }
