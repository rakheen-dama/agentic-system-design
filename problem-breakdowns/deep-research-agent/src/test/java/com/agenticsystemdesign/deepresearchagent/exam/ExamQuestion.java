package com.agenticsystemdesign.deepresearchagent.exam;

import com.agenticsystemdesign.deepresearchagent.question.Asked;
import com.agenticsystemdesign.deepresearchagent.question.Question;
import com.agenticsystemdesign.deepresearchagent.search.FrozenWeb;

/** One question with its key, the day on which it is asked, and the web in which it is looked for. */
public record ExamQuestion(String id, Question question, Asked asked, FrozenWeb web, Key key) { }
