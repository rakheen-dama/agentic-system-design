package com.agenticsystemdesign.agentsandharnesses.verify;

import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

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
            + Probe.PACKAGE + " or like a java.lang type (at most " + Workbench.MAX_CLASSES + " classes)";

    private static final Pattern CLASS_FILE = Pattern.compile("shop/([A-Za-z0-9_$]+)\\.class");
    private static final Set<String> RESERVED = Set.of("java", "shop", Probe.PACKAGE);

    private PackageRule() {
    }

    /**
     * @param classFiles every file javac wrote for the agent's code, compiled on its own (shop/Checkout.class), or
     *                   null if that list couldn't be read whole: then the code is refused (fail closed)
     */
    static Optional<String> refusal(List<String> classFiles) {
        if (classFiles == null) {
            return Optional.of(MESSAGE);
        }
        for (String path : classFiles) {
            var match = CLASS_FILE.matcher(path);
            if (!match.matches() || !allowed(match.group(1))) {
                return Optional.of(MESSAGE);
            }
        }
        return Optional.empty();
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
