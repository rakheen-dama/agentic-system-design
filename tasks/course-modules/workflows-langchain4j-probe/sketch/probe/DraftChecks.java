package com.agenticsystemdesign.workflows.loop;
import java.nio.file.*;
/** The 12 labelled drafts of the original: what code finds in each. */
class DraftChecks { public static void main(String[] a) throws Exception { var briefs = LiveLoop.YAML.readTree(Files.readString(Path.of("briefs.yaml"))); for (var d : LiveLoop.YAML.readTree(Files.readString(Path.of("drafts.yaml")))) { var b = LiveLoop.find(briefs, d.path("brief").asString()); String t = d.path("text").asString(); System.out.println(d.path("id").asString() + " planted " + d.path("violates").asString("nothing") + " -> code " + LiveLoop.notice(b).check(t) + " traps " + LiveLoop.traps(b, t)); } } }
