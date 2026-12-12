package com.agenticsystemdesign.agentsandharnesses.verify;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * javac doesn't tie a file's folder to its package: a file under src/shop can declare {@code package harness;} and
 * put a stand-in class beside the probe, or declare {@code shop.System} and take over {@code System.out} for every
 * class in the shop package, the original tests included (first build's security review). So the agent's code is
 * compiled on its own, and this rule reads what javac actually produced, not the source text: every class must be
 * in package {@code shop}, and no type may be named {@code java}, {@code shop}, the probe's package, or after a
 * {@code java.lang} type (which a same-package class shadows).
 * <p>
 * A violation makes the verdict NOT_FIXED, not UNVERIFIED: the checks could run; it is the change itself that the
 * harness won't vouch for, and running again gives the same answer. The model is told the rule, so it can comply.
 */
final class PackageRule {

    static final String MESSAGE = "every source must declare package shop, and no type may be named java, shop, "
            + Probe.PACKAGE + " or like a java.lang type";

    private static final Pattern CLASS_FILE = Pattern.compile("shop/([A-Za-z0-9_$]+)\\.class");
    private static final Set<String> RESERVED = Set.of("java", "shop", Probe.PACKAGE);

    private PackageRule() {
    }

    /** @param classes the output directory of the agent's code, compiled on its own */
    static Optional<String> refusal(Path classes) {
        try (Stream<Path> files = Files.walk(classes)) {
            List<String> paths = files.filter(Files::isRegularFile)
                    .map(f -> classes.relativize(f).toString().replace('\\', '/')).toList();
            for (String path : paths) {
                var match = CLASS_FILE.matcher(path);
                if (!match.matches() || !allowed(match.group(1))) {
                    return Optional.of(MESSAGE);
                }
            }
            return Optional.empty();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean allowed(String binaryName) {
        String[] names = binaryName.split("\\$");
        for (String name : names) {
            if (RESERVED.contains(name)) {
                return false;
            }
        }
        return !isJavaLangType(names[0]);
    }

    private static boolean isJavaLangType(String simpleName) {
        try {
            Class.forName("java.lang." + simpleName, false, null); // the bootstrap loader: JDK classes only
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }
}
