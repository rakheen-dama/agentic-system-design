package com.agenticsystemdesign.memory.web;

import com.agenticsystemdesign.memory.Customers;
import com.agenticsystemdesign.memory.file.CustomerFile;
import com.agenticsystemdesign.memory.file.FileQueries;
import com.agenticsystemdesign.memory.file.Subject;
import com.agenticsystemdesign.memory.forget.ForgetPreview;
import com.agenticsystemdesign.memory.forget.ForgetPreview.Fate;
import com.agenticsystemdesign.memory.forget.Forgetting;
import com.agenticsystemdesign.memory.log.Message;
import com.agenticsystemdesign.memory.log.MessageLog;
import com.agenticsystemdesign.memory.log.Refused;
import com.agenticsystemdesign.memory.log.Sentence;
import com.agenticsystemdesign.memory.naive.PlainNotes;
import com.agenticsystemdesign.memory.run.Run;
import com.agenticsystemdesign.memory.run.Runs;
import com.agenticsystemdesign.memory.tidy.TidyUp;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The customer's file, tidying and forgetting; and the same for the plain notes, without the fix. */
@RestController
class FileController {

    record FileView(String text, List<String> notes, CustomerFile file) { }

    record Tidied(String runId, TidyUp.Report report) { }

    /** @param stays the numbers of all sentences that stay; with {@code shown} it is the click */
    record Forget(Subject subject, String shown, List<Long> stays) { }

    /** Before the click the three lists, with the hash that confirms them; after it, what stayed. */
    record Forgotten(String shown, List<ForgetPreview.Line> lists, List<Long> proposed, List<Sentence> stayed) { }

    record Notes(String runId, List<String> notes) { }

    record Words(String words) { }

    private final FileQueries files;
    private final TidyUp tidyUp;
    private final Forgetting forgetting;
    private final PlainNotes plainNotes;
    private final MessageLog log;
    private final Customers customers;
    private final Runs runs;

    FileController(FileQueries files, TidyUp tidyUp, Forgetting forgetting, PlainNotes plainNotes, MessageLog log,
                   Customers customers, Runs runs) {
        this.files = files;
        this.tidyUp = tidyUp;
        this.forgetting = forgetting;
        this.plainNotes = plainNotes;
        this.log = log;
        this.customers = customers;
        this.runs = runs;
    }

    @GetMapping("/customers/{customer}/file")
    FileView file(@PathVariable String customer, @RequestParam(required = false) LocalDate on) {
        CustomerFile file = on == null ? files.today(customer) : files.file(customer, on);
        return new FileView(file.print(true), file.notes(), file);
    }

    @PostMapping("/customers/{customer}/tidying")
    Tidied tidy(@PathVariable String customer) {
        CustomerFile file = files.today(customer);
        Run run = runs.start();
        return new Tidied(run.id(), tidyUp.run(run, file));
    }

    @PostMapping("/customers/{customer}/forgetting")
    Forgotten forget(@PathVariable String customer, @RequestBody Forget forget) {
        files.today(customer); // 404 for a customer we don't have
        if (forget.subject() == null || (forget.shown() == null) != (forget.stays() == null)) {
            throw Refused.badRequest("it needs a subject; the click also what was shown, and the sentences that stay");
        }
        if (forget.shown() != null) {
            return new Forgotten(null, null, null,
                    forgetting.confirm(customer, forget.subject(), forget.shown(), forget.stays()));
        }
        ForgetPreview preview = forgetting.preview(customer, forget.subject());
        return new Forgotten(preview.hash(), preview.lines(), preview.ids(Fate.STAYS_UNLESS_YOU_REMOVE_IT), null);
    }

    // ── Without the fix, and starting again ──────────────────────────

    @PostMapping("/plain-notes/{customer}/reading")
    Notes remember(@PathVariable String customer) {
        List<Message> messages = log.all(customer, files.today(customer).day());
        Run run = runs.start();
        return new Notes(run.id(), plainNotes.remember(run, customer, messages));
    }

    @PostMapping("/plain-notes/{customer}/tidying")
    Notes tidyNotes(@PathVariable String customer) {
        String name = files.today(customer).name();
        Run run = runs.start();
        return new Notes(run.id(), plainNotes.tidy(run, customer, name));
    }

    @PostMapping("/plain-notes/{customer}/forgetting")
    Notes forgetNotes(@PathVariable String customer, @RequestBody Words words) {
        if (words.words() == null || words.words().isBlank()) {
            throw Refused.badRequest("which words?");
        }
        return new Notes(null, plainNotes.forget(customer, words.words()));
    }

    @PostMapping("/reset")
    void reset() throws IOException {
        plainNotes.clear();
        customers.reset();
    }
}
