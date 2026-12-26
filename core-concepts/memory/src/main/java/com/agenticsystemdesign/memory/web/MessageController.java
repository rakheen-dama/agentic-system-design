package com.agenticsystemdesign.memory.web;

import com.agenticsystemdesign.memory.answer.Answer;
import com.agenticsystemdesign.memory.answer.AnswerStep;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.FactWriter.Filed;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.naive.LatestWins;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.read.Reader;
import com.agenticsystemdesign.memory.rival.WholeRecord;
import com.agenticsystemdesign.memory.run.Run;
import com.agenticsystemdesign.memory.run.Runs;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** What customers write, having it read, and what the tuner asks. */
@RestController
@RequestMapping("/customers/{customer}")
class MessageController {

    /** @param at a time or a day; without it, now */
    record Letter(String at, String text) { }

    record Reading(String runId, List<Filed> filed, List<String> notes) { }

    enum Version { FILE, WHOLE_RECORD, PLAIN_NOTES, LATEST_WINS }

    /** @param on the day to ask about; without it, today */
    record Question(String question, Version version, LocalDate on) { }

    private final MessageLog log;
    private final FileQueries files;
    private final Reader reader;
    private final AnswerStep answers;
    private final WholeRecord wholeRecord;
    private final PlainNotes plainNotes;
    private final LatestWins latestWins;
    private final Runs runs;

    MessageController(MessageLog log, FileQueries files, Reader reader, AnswerStep answers,
                      WholeRecord wholeRecord, PlainNotes plainNotes, LatestWins latestWins, Runs runs) {
        this.log = log;
        this.files = files;
        this.reader = reader;
        this.answers = answers;
        this.wholeRecord = wholeRecord;
        this.plainNotes = plainNotes;
        this.latestWins = latestWins;
        this.runs = runs;
    }

    @PostMapping("/messages")
    long post(@PathVariable String customer, @RequestBody Letter letter) {
        if (letter.text() == null) {
            throw Refused.badRequest("a message needs a text");
        }
        files.today(customer); // 404 for a customer we don't have
        return log.post(customer, log.time(letter.at()), letter.text());
    }

    @PostMapping("/reading")
    Reading read(@PathVariable String customer) {
        files.today(customer);
        Run run = runs.start();
        return new Reading(run.id(), reader.readAll(run, customer), files.today(customer).notes());
    }

    @PostMapping("/questions")
    Answer ask(@PathVariable String customer, @RequestBody Question asked) {
        CustomerFile file = asked.on() == null ? files.today(customer) : files.file(customer, asked.on());
        String question = AnswerStep.checked(asked.question());
        Run run = runs.start();
        return switch (asked.version() == null ? Version.FILE : asked.version()) {
            case FILE -> answers.answer(run, file, question);
            case WHOLE_RECORD -> wholeRecord.answer(run, file, log.all(customer, file.day()), question);
            case PLAIN_NOTES -> new Answer(true, plainNotes.ask(run, customer, file.name(), question),
                    List.of(), List.of(), run.id());
            case LATEST_WINS -> answers.answer(run, latestWins.write(run, file, log.all(customer, file.day())),
                    List.of(), question);
        };
    }
}
