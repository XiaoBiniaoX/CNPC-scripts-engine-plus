package top.cnpcscripting.es2024;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.SourceSection;
import top.cnpcplus.api.script.ScriptCheckApi;

final class Es2024SyntaxCheck {
    private Es2024SyntaxCheck() {}

    static void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        // No globals, eval, hook invocation or execution of the returned parse target.
        try (Context context = Es2024Runtime.builder().build()) {
            context.parse(Es2024Runtime.source(source.text()));
        } catch (PolyglotException failure) {
            if (!failure.isSyntaxError()) throw failure;
            SourceSection location = failure.getSourceLocation();
            boolean located = location != null && location.isAvailable();
            int start = located ? location.getCharIndex() : 0;
            int length = located ? Math.max(1, location.getCharLength()) : 1;
            reporter.report(ScriptCheckApi.Severity.ERROR, start, length,
                    "cnpcscripting.check.finding", "ES2024: " + failure.getMessage());
        }
    }
}
