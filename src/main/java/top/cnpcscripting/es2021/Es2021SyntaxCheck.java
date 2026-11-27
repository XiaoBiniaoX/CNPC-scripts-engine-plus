package top.cnpcscripting.es2021;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.PolyglotException;
import org.graalvm.polyglot.SourceSection;
import org.graalvm.polyglot.Source;
import com.oracle.js.parser.ParserException;
import com.oracle.js.parser.Token;
import bin.cnpcplus.api.script.ScriptCheckApi;

final class Es2021SyntaxCheck {
    private Es2021SyntaxCheck() {}

    static void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        // No globals, eval, hook invocation or execution of the returned parse target.
        try {
            Source script = Es2021Runtime.source(source.text());
            if (script.getMimeType().endsWith("+module")) {
                Es2021Runtime.checkModule(script.getName(), source.text());
            } else {
                try (Context context = Es2021Runtime.builder().build()) { context.parse(script); }
            }
        } catch (ParserException failure) {
            reporter.report(ScriptCheckApi.Severity.ERROR, failure.getPosition(),
                    Math.max(1, Token.descLength(failure.getToken())),
                    "cnpcscripting.check.finding", "ES2021: " + failure.getMessage());
        } catch (PolyglotException failure) {
            if (!failure.isSyntaxError()) throw failure;
            SourceSection location = failure.getSourceLocation();
            boolean located = location != null && location.isAvailable();
            int start = located ? location.getCharIndex() : 0;
            int length = located ? Math.max(1, location.getCharLength()) : 1;
            reporter.report(ScriptCheckApi.Severity.ERROR, start, length,
                    "cnpcscripting.check.finding", "ES2021: " + failure.getMessage());
        }
    }
}
