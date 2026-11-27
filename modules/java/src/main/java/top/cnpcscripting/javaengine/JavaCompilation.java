package top.cnpcscripting.javaengine;

import org.eclipse.jdt.core.compiler.InvalidInputException;
import org.eclipse.jdt.internal.compiler.DefaultErrorHandlingPolicies;
import org.eclipse.jdt.internal.compiler.batch.CompilationUnit;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFileConstants;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFileReader;
import org.eclipse.jdt.internal.compiler.classfmt.ClassFormatException;
import org.eclipse.jdt.internal.compiler.env.ICompilationUnit;
import org.eclipse.jdt.internal.compiler.env.INameEnvironment;
import org.eclipse.jdt.internal.compiler.env.NameEnvironmentAnswer;
import org.eclipse.jdt.internal.compiler.impl.CompilerOptions;
import org.eclipse.jdt.internal.compiler.parser.Scanner;
import org.eclipse.jdt.internal.compiler.parser.TerminalTokens;
import org.eclipse.jdt.internal.compiler.problem.DefaultProblemFactory;
import org.objectweb.asm.*;

import java.io.IOException;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** In-memory Java 21 compiler. Resolves types from NeoForge's loader, not java.class.path. */
final class JavaCompilation {
    static final String PAGE = "top.cnpcscripting.generated.Page";
    static final String BINDINGS = "top.cnpcscripting.generated.Bindings";
    private static final String PREFIX = "package top.cnpcscripting.generated;\n";
    private static final String HEADER = "\npublic class Page extends Bindings {\n";
    private record ImportSpan(int original, int compiled, int length) {}
    record Problem(boolean error, int offset, int length, String message) {}
    record Result(Map<String, byte[]> classes, List<Problem> problems) {
        boolean hasErrors() { return problems.stream().anyMatch(Problem::error); }
    }
    private JavaCompilation() {}

    static Map<String, Class<?>> bindingTypes(Map<String, ?> globals) {
        Map<String, Class<?>> types = new LinkedHashMap<>();
        globals.forEach((name, value) -> {
            // These two native CNPC bindings have generic declarations on JavaScriptBase.
            if (name.equals("log") || name.equals("dump")) return;
            if (value != null && name.matches("[A-Za-z_$][A-Za-z0-9_$]*"))
                types.put(name, publicType(value.getClass()));
        });
        return types;
    }

    private static Class<?> publicType(Class<?> type) {
        if (Modifier.isPublic(type.getModifiers()) && type.getCanonicalName() != null
                && (type.getEnclosingClass() == null || Modifier.isPublic(type.getEnclosingClass().getModifiers()))) return type;
        for (Class<?> contract : type.getInterfaces())
            if (Modifier.isPublic(contract.getModifiers())) return contract;
        return type.getSuperclass() == null ? Object.class : publicType(type.getSuperclass());
    }

    static Result compile(String source, Map<String, Class<?>> bindings) {
        var imports = new StringBuilder(PREFIX);
        var spans = new ArrayList<ImportSpan>();
        char[] body = source.toCharArray();
        Scanner scanner = new Scanner();
        scanner.sourceLevel = ClassFileConstants.JDK21;
        scanner.complianceLevel = ClassFileConstants.JDK21;
        scanner.setSource(body);
        try {
            int depth = 0, token;
            while ((token = scanner.getNextToken()) != TerminalTokens.TokenNameEOF) {
                if (token == TerminalTokens.TokenNameLBRACE) depth++;
                else if (token == TerminalTokens.TokenNameRBRACE) depth--;
                else if (depth == 0 && token == TerminalTokens.TokenNameimport) {
                    int start = scanner.startPosition;
                    do { token = scanner.getNextToken(); }
                    while (token != TerminalTokens.TokenNameSEMICOLON && token != TerminalTokens.TokenNameEOF);
                    if (token == TerminalTokens.TokenNameEOF) break;
                    int end = scanner.currentPosition;
                    spans.add(new ImportSpan(start, imports.length(), end - start));
                    imports.append(source, start, end).append('\n');
                    for (int i = start; i < end; i++)
                        if (body[i] != '\n' && body[i] != '\r') body[i] = ' ';
                }
            }
        } catch (InvalidInputException ignored) {
            // Let the compiler report lexical errors with source positions below.
        }
        int bodyStart = imports.length() + HEADER.length();
        String page = imports + HEADER + new String(body) + "\n}\n";
        StringBuilder fields = new StringBuilder("package top.cnpcscripting.generated;\npublic class Bindings extends ")
                .append(JavaScriptBase.class.getName()).append(" {\n");
        bindings.forEach((name, type) -> fields.append("public ").append(type.getCanonicalName()).append(' ').append(name).append(";\n"));
        fields.append("}\n");
        ICompilationUnit[] units = {
                new CompilationUnit(page.toCharArray(), "Page.java", "UTF-8"),
                new CompilationUnit(fields.toString().toCharArray(), "Bindings.java", "UTF-8")};
        Map<String, byte[]> classes = new HashMap<>();
        List<Problem> problems = new ArrayList<>();
        Map<String, String> options = new HashMap<>();
        options.put(CompilerOptions.OPTION_Source, CompilerOptions.VERSION_21);
        options.put(CompilerOptions.OPTION_Compliance, CompilerOptions.VERSION_21);
        options.put(CompilerOptions.OPTION_TargetPlatform, CompilerOptions.VERSION_21);
        options.put(CompilerOptions.OPTION_Process_Annotations, CompilerOptions.DISABLED);
        options.put(CompilerOptions.OPTION_LineNumberAttribute, CompilerOptions.GENERATE);
        options.put(CompilerOptions.OPTION_SourceFileAttribute, CompilerOptions.GENERATE);
        var compiler = new org.eclipse.jdt.internal.compiler.Compiler(new Types(),
                DefaultErrorHandlingPolicies.proceedWithAllProblems(), options, result -> {
            if (result.getProblems() != null) for (var problem : result.getProblems()) {
                if (!problem.isError() && !problem.isWarning()) continue;
                boolean synthetic = new String(result.getFileName()).equals("Bindings.java");
                if (synthetic && !problem.isError()) continue;
                int start = originalOffset(problem.getSourceStart(), bodyStart, source.length(), spans);
                int end = originalOffset(problem.getSourceEnd() + 1, bodyStart, source.length(), spans);
                String message = problem.getMessage();
                if (synthetic) message = "Engine binding: " + message;
                problems.add(new Problem(problem.isError(), start, Math.max(1, end - start), message));
            }
            for (var file : result.getClassFiles()) {
                classes.put(new String(file.fileName()).replace('/', '.'), file.getBytes());
            }
        }, new DefaultProblemFactory(Locale.getDefault()));
        // Annotation processing and class definition are deliberately absent in the checking path.
        compiler.compile(units);
        // The generated wrapper/import block must not shift runtime source locations.
        int lineOffset = (int) (imports.toString() + HEADER).chars().filter(c -> c == '\n').count();
        classes.replaceAll((name, bytes) -> {
            if (!name.equals(PAGE) && !name.startsWith(PAGE + "$")) return bytes;
            ClassWriter writer = new ClassWriter(0);
            new ClassReader(bytes).accept(new ClassVisitor(Opcodes.ASM9, writer) {
                @Override public MethodVisitor visitMethod(int access, String method, String descriptor,
                                                            String signature, String[] exceptions) {
                    return new MethodVisitor(Opcodes.ASM9,
                            super.visitMethod(access, method, descriptor, signature, exceptions)) {
                        @Override public void visitLineNumber(int line, Label start) {
                            super.visitLineNumber(Math.max(1, line - lineOffset), start);
                        }
                    };
                }
            }, 0);
            return writer.toByteArray();
        });
        return new Result(Map.copyOf(classes), List.copyOf(problems));
    }

    private static int originalOffset(int compiled, int bodyStart, int length, List<ImportSpan> imports) {
        for (ImportSpan span : imports)
            if (compiled >= span.compiled() && compiled <= span.compiled() + span.length())
                return span.original() + compiled - span.compiled();
        return Math.max(0, Math.min(length, compiled - bodyStart));
    }

    private static final class Types implements INameEnvironment {
        private final ClassLoader loader = JavaCompilation.class.getClassLoader();
        private final Map<String, NameEnvironmentAnswer> cache = new HashMap<>();

        @Override public NameEnvironmentAnswer findType(char[][] name) {
            return find(join(name));
        }
        @Override public NameEnvironmentAnswer findType(char[] name, char[][] owner) {
            String prefix = join(owner);
            return find(prefix.isEmpty() ? new String(name) : prefix + "." + new String(name));
        }
        private NameEnvironmentAnswer find(String name) {
            if (cache.containsKey(name)) return cache.get(name);
            String path = name.replace('.', '/') + ".class";
            NameEnvironmentAnswer answer = null;
            try (var stream = loader.getResourceAsStream(path)) {
                if (stream != null) answer = new NameEnvironmentAnswer(ClassFileReader.read(stream, path), null);
            } catch (IOException | ClassFormatException failure) {
                throw new IllegalStateException("Could not read compiler type " + name, failure);
            }
            cache.put(name, answer);
            return answer;
        }
        @Override public boolean isPackage(char[][] owner, char[] name) {
            String prefix = join(owner);
            String full = prefix.isEmpty() ? new String(name) : prefix + "." + new String(name);
            return !full.equals(PAGE) && !full.equals(BINDINGS) && find(full) == null;
        }
        private static String join(char[][] name) {
            // ECJ passes null for the unnamed root package in INameEnvironment queries.
            if (name == null) return "";
            var parts = new ArrayList<String>(name.length);
            for (char[] part : name) parts.add(new String(part));
            return String.join(".", parts);
        }
        @Override public void cleanup() { cache.clear(); }
    }
}
