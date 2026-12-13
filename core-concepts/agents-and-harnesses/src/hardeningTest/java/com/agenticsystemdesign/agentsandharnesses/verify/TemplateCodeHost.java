package com.agenticsystemdesign.agentsandharnesses.verify;

import com.agenticsystemdesign.agentsandharnesses.contracts.CodeHost;
import com.agenticsystemdesign.agentsandharnesses.contracts.CodeRevision;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishRequest;
import com.agenticsystemdesign.agentsandharnesses.contracts.PublishResult;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.NoSuchElementException;
import java.util.SortedMap;
import java.util.TreeMap;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/** A read-only code host with one revision, r1: the workspace template, as the real code host seeds it. */
final class TemplateCodeHost implements CodeHost {

    static final String BASE = "r1";
    private static final String ROOT = "workspace-template/";

    private final CodeRevision r1;

    TemplateCodeHost() {
        SortedMap<String, String> files = new TreeMap<>();
        try {
            for (Resource file : new PathMatchingResourcePatternResolver().getResources("classpath:" + ROOT + "**/*.java")) {
                String url = file.getURL().toString();
                files.put(url.substring(url.lastIndexOf(ROOT) + ROOT.length()),
                        file.getContentAsString(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        r1 = new CodeRevision(BASE, null, files);
    }

    SortedMap<String, String> files() {
        return new TreeMap<>(r1.files());
    }

    @Override
    public CodeRevision revision(String id) {
        if (!id.equals(BASE)) {
            throw new NoSuchElementException(id);
        }
        return r1;
    }

    @Override
    public String head(String branch) {
        return BASE;
    }

    @Override
    public PublishResult publish(PublishRequest request) {
        throw new UnsupportedOperationException("read-only");
    }
}
