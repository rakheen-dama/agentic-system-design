package com.agenticsystemdesign.codereviewbot.graph;

import java.util.Set;

/**
 * What the compiler knows about one source file. The code graph is one of these per file, so replacing a file's facts
 * replaces exactly its entries.
 *
 * @param declarations the types, methods and fields it declares
 * @param references   the places it uses a symbol declared in the repository
 * @param dependsOn    the other files its facts were worked out from: if one of them changes, these may be wrong
 * @param identifiers  every simple name written in it: a new type of that name may change what it means
 */
public record FileFacts(String path, Set<Declaration> declarations, Set<Reference> references,
                        Set<String> dependsOn, Set<String> identifiers) {

    /**
     * @param symbol    its full name, e.g. {@code lane.marrow.season.Season#end()}
     * @param overrides the symbols it overrides or implements, so a call through an interface finds it
     */
    public record Declaration(String symbol, String name, String kind, int line, Set<String> overrides) { }

    public record Reference(String symbol, String name, int line) { }
}
