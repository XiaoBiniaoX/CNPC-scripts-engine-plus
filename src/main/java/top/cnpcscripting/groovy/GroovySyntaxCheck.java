package top.cnpcscripting.groovy;

import org.codehaus.groovy.control.CompilationFailedException;
import org.codehaus.groovy.control.SourceUnit;
import org.codehaus.groovy.control.messages.SyntaxErrorMessage;
import bin.cnpcplus.api.script.ScriptCheckApi;

/** Stop before semantic analysis/AST transformations. @Grab and user code never run here. */
final class GroovySyntaxCheck {
    private GroovySyntaxCheck() {}

    static void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        SourceUnit unit = SourceUnit.create("Script.groovy", source.text(), 100);
        try {
            unit.parse();
            unit.completePhase();
            unit.nextPhase();
            unit.convert();
        } catch (CompilationFailedException failure) {
            if (!unit.getErrorCollector().hasErrors()) {
                reporter.report(ScriptCheckApi.Severity.ERROR, 0, 1,
                        "cnpcscripting.check.finding", failure.getMessage());
                return;
            }
        }
        if (!unit.getErrorCollector().hasErrors()) return;
        for (var message : unit.getErrorCollector().getErrors()) {
            if (message instanceof SyntaxErrorMessage syntax) {
                var error = syntax.getCause();
                int start = offset(source.text(), error.getStartLine(), error.getStartColumn());
                int end = offset(source.text(), error.getEndLine(), error.getEndColumn());
                reporter.report(ScriptCheckApi.Severity.ERROR, start, Math.max(1, end - start),
                        "cnpcscripting.check.finding", "Groovy: " + error.getOriginalMessage());
            } else {
                reporter.report(ScriptCheckApi.Severity.ERROR, 0, 1,
                        "cnpcscripting.check.finding", "Groovy: " + message);
            }
        }
    }

    private static int offset(String text, int line, int column) {
        int start = 0;
        for (int current = 1; current < line; current++) {
            int end = text.indexOf('\n', start);
            if (end < 0) return text.length();
            start = end + 1;
        }
        // Groovy's ANTLR parser counts Unicode code points; the editor uses UTF-16.
        int end = text.indexOf('\n', start);
        if (end < 0) end = text.length();
        return text.offsetByCodePoints(start, Math.min(Math.max(0, column - 1), text.codePointCount(start, end)));
    }
}
