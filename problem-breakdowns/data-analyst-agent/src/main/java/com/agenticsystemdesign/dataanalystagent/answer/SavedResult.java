package com.agenticsystemdesign.dataanalystagent.answer;

import com.agenticsystemdesign.dataanalystagent.compile.Query;
import com.agenticsystemdesign.dataanalystagent.desk.Login;
import com.agenticsystemdesign.dataanalystagent.gate.Table;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** @param dataThrough the last day that the data covered */
public record SavedResult(UUID id, UUID question, Login login, Query query, Table table, LocalDate dataThrough,
                          Instant at) { }
