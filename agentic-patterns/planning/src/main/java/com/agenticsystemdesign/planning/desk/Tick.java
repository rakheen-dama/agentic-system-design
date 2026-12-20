package com.agenticsystemdesign.planning.desk;

import java.util.List;

/**
 * What the desk did in one tick.
 *
 * @param did     the step and how it ended, or that the job was planned
 * @param refused the problems of each plan that was refused in this round of planning
 * @param then    where that leaves the job
 * @param scores  why this job: what every open job scored
 */
public record Tick(int number, String job, String did, List<List<String>> refused, String then,
                   List<Backlog.Score> scores) { }
