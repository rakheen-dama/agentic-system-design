package com.agenticsystemdesign.evals.review;

import com.agenticsystemdesign.evals.evalset.CaseStore;
import com.agenticsystemdesign.evals.evalset.EvalCase;
import com.agenticsystemdesign.evals.evalset.Provenance;
import com.agenticsystemdesign.evals.evalset.Split;
import com.agenticsystemdesign.evals.evalset.StoredCase;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * An eval set in memory that records what was admitted, so promotion tests don't depend on the eval set's
 * database store (another package's). Like the real one, it refuses a case without a reviewer.
 */
public class InMemoryCaseStore implements CaseStore {

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        InMemoryCaseStore inMemoryCaseStore() {
            return new InMemoryCaseStore();
        }
    }

    private final List<StoredCase> admitted = new CopyOnWriteArrayList<>();

    public List<StoredCase> admitted() {
        return List.copyOf(admitted);
    }

    @Override
    public List<StoredCase> active() {
        return admitted();
    }

    @Override
    public Optional<StoredCase> get(String caseId, int version) {
        return admitted.stream().filter(c -> c.caseId().equals(caseId) && c.version() == version).findFirst();
    }

    @Override
    public StoredCase admit(EvalCase body, Provenance provenance, Split split) {
        if (provenance.reviewedBy() == null || provenance.reviewedBy().isBlank()) {
            throw new IllegalArgumentException("a case needs a reviewer");
        }
        int version = (int) admitted.stream().filter(c -> c.caseId().equals(body.caseId())).count() + 1;
        StoredCase stored = new StoredCase(body, version, "in-memory", split, provenance);
        admitted.add(stored);
        return stored;
    }

    @Override
    public String setVersion(List<StoredCase> cases) {
        return "in-memory";
    }
}
