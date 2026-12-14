package com.agenticsystemdesign.supportagent.conversation;

/**
 * Which kind of turn this is. CHEAP: ordinary questions (tracking, policy), thinking off, read-only tools. STRONG:
 * investigations and actions, thinking on, every tool. The guarantee is the tool set: a CHEAP turn has no tool that
 * can change anything, whatever the router got wrong.
 */
public enum Route { CHEAP, STRONG }
