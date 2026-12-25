package com.agenticsystemdesign.dataanalystagent.web;

import com.agenticsystemdesign.dataanalystagent.exam.Exam;
import com.agenticsystemdesign.dataanalystagent.exam.Exam.Candidate;
import com.agenticsystemdesign.dataanalystagent.exam.ExamQuestion;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport;
import com.agenticsystemdesign.dataanalystagent.exam.ExamReport.Result;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** The questions that the desk was tuned on, graded. It takes minutes, in the request, one exam at a time. */
@RestController
class ExamController {

    record ExamRequest(List<Candidate> systems) { }

    record ExamView(boolean complete, String text, List<Result> results) { }

    private final Exam exam;
    private final AtomicBoolean running = new AtomicBoolean();

    ExamController(Exam exam) {
        this.exam = exam;
    }

    @PostMapping(path = "/exam", consumes = MediaType.APPLICATION_JSON_VALUE)
    ExamView exam(@RequestBody ExamRequest request) {
        if (request.systems() == null || request.systems().isEmpty() || request.systems().contains(null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "systems: some of RAW_SQL, CLEAN_SQL, DESK");
        }
        if (!running.compareAndSet(false, true)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "an exam is running already");
        }
        try {
            List<Candidate> systems = request.systems().stream().distinct().toList();
            ExamReport report = exam.sit(systems, ExamQuestion.tuning(), each -> { });
            return new ExamView(report.isComplete(), report.text(), report.results());
        } finally {
            running.set(false);
        }
    }
}
