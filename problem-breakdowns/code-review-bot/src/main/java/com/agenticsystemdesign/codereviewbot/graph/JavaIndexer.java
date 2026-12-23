package com.agenticsystemdesign.codereviewbot.graph;

import com.agenticsystemdesign.codereviewbot.graph.FileFacts.Declaration;
import com.agenticsystemdesign.codereviewbot.graph.FileFacts.Reference;
import com.sun.source.tree.ClassTree;
import com.sun.source.tree.CompilationUnitTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.MemberReferenceTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.tree.MethodTree;
import com.sun.source.tree.NewClassTree;
import com.sun.source.tree.Tree;
import com.sun.source.tree.VariableTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.ExecutableElement;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.IntersectionType;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.TypeVariable;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

/**
 * Asks the Java compiler what each name in a file means. Text search finds every {@code find(}; the compiler knows
 * which class each one belongs to, because it has to.
 *
 * <p>It can index a few files against the rest of the repository: the others are read only as far as those few need.
 * Nothing in the repository is run: annotation processing is off and no class files are written. Code that doesn't
 * compile still gives the names that do resolve.
 */
public final class JavaIndexer {

    private final JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();

    /** Every file's facts. */
    public Map<String, FileFacts> index(Map<String, String> sources) {
        return index(sources, sources.keySet());
    }

    /**
     * The facts of the files in {@code only}.
     *
     * @param sources every Java file of the revision, by path
     */
    public Map<String, FileFacts> index(Map<String, String> sources, Set<String> only) {
        Map<String, FileFacts> facts = new TreeMap<>();
        if (only.isEmpty()) {
            return facts;
        }
        try (var files = new RepositoryFiles(compiler.getStandardFileManager(null, null, null), sources)) {
            var units = only.stream().sorted().map(files::source).toList();
            var task = (JavacTask) compiler.getTask(null, files, new DiagnosticCollector<JavaFileObject>(),
                    List.of("-proc:none", "-implicit:none", "-Xmaxerrs", "10000"), null, units);
            List<CompilationUnitTree> parsed = new ArrayList<>();
            task.parse().forEach(parsed::add);
            task.analyze();
            for (CompilationUnitTree unit : parsed) {
                String path = RepositoryFiles.pathOf(unit.getSourceFile());
                facts.put(path, new Reader(task, unit, path, files).read());
            }
            return facts;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** Walks one file's tree and writes down what each name resolved to. */
    private static final class Reader extends TreePathScanner<Void, Void> {

        private final Trees trees;
        private final Types types;
        private final Elements elements;
        private final CompilationUnitTree unit;
        private final String path;
        private final RepositoryFiles files;
        private final Set<Declaration> declarations = new HashSet<>();
        private final Set<Reference> references = new HashSet<>();
        private final Set<String> dependsOn = new TreeSet<>();
        private final Set<String> identifiers = new TreeSet<>();
        private final Set<TypeElement> seenTypes = new HashSet<>();

        Reader(JavacTask task, CompilationUnitTree unit, String path, RepositoryFiles files) {
            this.trees = Trees.instance(task);
            this.types = task.getTypes();
            this.elements = task.getElements();
            this.unit = unit;
            this.path = path;
            this.files = files;
        }

        FileFacts read() {
            scan(unit, null);
            dependsOn.remove(path);
            return new FileFacts(path, Set.copyOf(declarations), Set.copyOf(references), Set.copyOf(dependsOn),
                    Set.copyOf(identifiers));
        }

        /** Every tree's type counts, named or not: {@code list.next().name()} depends on what next() returns. */
        @Override
        public Void scan(Tree tree, Void unused) {
            if (tree != null && getCurrentPath() != null) {
                dependOnType(trees.getTypeMirror(new com.sun.source.util.TreePath(getCurrentPath(), tree)), 0);
            }
            return super.scan(tree, unused);
        }

        @Override
        public Void visitClass(ClassTree tree, Void unused) {
            if (trees.getElement(getCurrentPath()) instanceof TypeElement type && !tree.getSimpleName().isEmpty()) {
                declare(type, tree);
                dependOnType(type.asType(), 0);
                if (type.getKind() == ElementKind.RECORD) {
                    declareAccessors(type, tree);
                }
            }
            return super.visitClass(tree, unused);
        }

        @Override
        public Void visitMethod(MethodTree tree, Void unused) {
            Element method = trees.getElement(getCurrentPath());
            if (method != null && elements.getOrigin(method) == Elements.Origin.EXPLICIT) {
                declare(method, tree);
            }
            return super.visitMethod(tree, unused);
        }

        @Override
        public Void visitVariable(VariableTree tree, Void unused) {
            Element variable = trees.getElement(getCurrentPath());
            if (variable != null && variable.getKind().isField()) {
                declare(variable, tree);
            }
            return super.visitVariable(tree, unused);
        }

        @Override
        public Void visitIdentifier(IdentifierTree tree, Void unused) {
            identifiers.add(tree.getName().toString());
            refer(tree);
            return super.visitIdentifier(tree, unused);
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree tree, Void unused) {
            identifiers.add(tree.getIdentifier().toString());
            refer(tree);
            return super.visitMemberSelect(tree, unused);
        }

        @Override
        public Void visitMemberReference(MemberReferenceTree tree, Void unused) {
            identifiers.add(tree.getName().toString());
            refer(tree);
            return super.visitMemberReference(tree, unused);
        }

        @Override
        public Void visitNewClass(NewClassTree tree, Void unused) {
            refer(tree);
            return super.visitNewClass(tree, unused);
        }

        /**
         * A record's implicit accessor has no source of its own: it lives on its component's line. The compiler calls
         * its origin EXPLICIT all the same, so what tells it from a written one is that it has no tree.
         */
        private void declareAccessors(TypeElement type, ClassTree tree) {
            for (Tree member : tree.getMembers()) {
                if (member instanceof VariableTree component) {
                    type.getRecordComponents().stream()
                            .filter(c -> c.getSimpleName().contentEquals(component.getName()))
                            .map(c -> c.getAccessor())
                            .filter(a -> a != null && trees.getTree(a) == null)
                            .forEach(a -> declare(a, component));
                }
            }
        }

        private void declare(Element element, Tree tree) {
            Set<String> overrides = element instanceof ExecutableElement method ? overridden(method) : Set.of();
            declarations.add(new Declaration(symbol(element), nameOf(element), element.getKind().name(),
                    lineOfName(element, tree), overrides));
        }

        private void refer(Tree tree) {
            Element element = trees.getElement(getCurrentPath());
            if (element == null || !(element.getKind().isField() || element.getKind().isDeclaredType()
                    || element instanceof ExecutableElement)) {
                return; // a local variable, a package, or a name that didn't resolve
            }
            String home = home(element);
            if (home != null) {
                dependsOn.add(home);
                references.add(new Reference(symbol(element), nameOf(element), endLine(tree)));
            }
        }

        private Set<String> overridden(ExecutableElement method) {
            TypeElement owner = (TypeElement) method.getEnclosingElement();
            Set<String> found = new TreeSet<>();
            for (TypeElement parent : withParents(owner)) {
                if (!parent.equals(owner) && home(parent) != null) {
                    ElementFilter.methodsIn(parent.getEnclosedElements()).stream()
                            .filter(m -> elements.overrides(method, m, owner))
                            .forEach(m -> found.add(symbol(m)));
                }
            }
            return Set.copyOf(found);
        }

        private Set<TypeElement> withParents(TypeElement type) {
            Set<TypeElement> all = new HashSet<>();
            collectParents(type, all);
            return all;
        }

        private void collectParents(TypeElement type, Set<TypeElement> into) {
            if (into.add(type)) {
                for (TypeMirror parent : types.directSupertypes(type.asType())) {
                    if (types.asElement(parent) instanceof TypeElement p) {
                        collectParents(p, into);
                    }
                }
            }
        }

        /** The files behind a type: its own, its parents', its type arguments' and its bounds'. */
        private void dependOnType(TypeMirror type, int depth) {
            if (type == null || depth > 8) {
                return;
            }
            switch (type) {
                case ArrayType a -> dependOnType(a.getComponentType(), depth + 1);
                case IntersectionType i -> i.getBounds().forEach(b -> dependOnType(b, depth + 1));
                case TypeVariable v -> dependOnType(v.getUpperBound(), depth + 1);
                case WildcardType w -> {
                    dependOnType(w.getExtendsBound(), depth + 1);
                    dependOnType(w.getSuperBound(), depth + 1);
                }
                case DeclaredType d -> {
                    d.getTypeArguments().forEach(a -> dependOnType(a, depth + 1));
                    if (d.asElement() instanceof TypeElement element && seenTypes.add(element)) {
                        withParents(element).stream().map(this::home).filter(h -> h != null)
                                .forEach(dependsOn::add);
                    }
                }
                default -> { }
            }
        }

        /** The repository file that declares {@code element}, or null for a library's. */
        private String home(Element element) {
            Element top = element;
            while (top != null && top.getEnclosingElement() != null
                    && top.getEnclosingElement().getKind() != ElementKind.PACKAGE) {
                top = top.getEnclosingElement();
            }
            return top instanceof TypeElement type ? files.pathOfType(type.getQualifiedName().toString()) : null;
        }

        private String symbol(Element element) {
            if (element instanceof TypeElement type) {
                return elements.getBinaryName(type).toString();
            }
            String owner = symbol(element.getEnclosingElement());
            if (element instanceof ExecutableElement method) {
                return owner + "#" + method.getSimpleName() + method.getParameters().stream()
                        .map(p -> types.erasure(p.asType()).toString())
                        .collect(Collectors.joining(",", "(", ")"));
            }
            return owner + "#" + element.getSimpleName();
        }

        /** What a developer would call it: a constructor goes by its class's name. */
        private static String nameOf(Element element) {
            return element.getKind() == ElementKind.CONSTRUCTOR
                    ? element.getEnclosingElement().getSimpleName().toString() : element.getSimpleName().toString();
        }

        /** A declaration's own line, past its annotations and modifiers. */
        private int lineOfName(Element element, Tree tree) {
            Tree modifiers = switch (tree) {
                case ClassTree c -> c.getModifiers();
                case MethodTree m -> m.getModifiers();
                case VariableTree v -> v.getModifiers();
                default -> null;
            };
            long start = trees.getSourcePositions().getStartPosition(unit, tree);
            long afterModifiers = modifiers == null ? -1 : trees.getSourcePositions().getEndPosition(unit, modifiers);
            return (int) unit.getLineMap().getLineNumber(Math.max(start, afterModifiers));
        }

        /** The line a reference's name is on: in a chained call that is where it ends, not where the chain starts. */
        private int endLine(Tree tree) {
            var positions = trees.getSourcePositions();
            long at = tree instanceof NewClassTree ? positions.getStartPosition(unit, tree)
                    : positions.getEndPosition(unit, tree) - 1;
            return (int) unit.getLineMap().getLineNumber(Math.max(0, at));
        }
    }
}
