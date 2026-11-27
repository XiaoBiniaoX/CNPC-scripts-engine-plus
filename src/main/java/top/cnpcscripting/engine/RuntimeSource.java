package top.cnpcscripting.engine;

import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptDiagnosticApi;
import bin.cnpcplus.api.script.SourceBundle;
import bin.cnpcplus.api.script.SourceUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Preserve CNPC's main-then-linked order and map combined positions back to the immutable bundle. */
public final class RuntimeSource {
    private final SourceBundle bundle;
    private final List<SourceUnit> units = new ArrayList<>();
    private final List<Integer> starts = new ArrayList<>();
    private final String text;

    public RuntimeSource(SourceBundle bundle) {
        this.bundle = bundle;
        units.add(bundle.main()); units.addAll(bundle.linked());
        StringBuilder joined = new StringBuilder();
        for (SourceUnit unit : units) {
            if (!starts.isEmpty()) joined.append('\n');
            starts.add(joined.length());
            joined.append(unit.text());
        }
        text = joined.toString();
    }

    public String text() { return text; }

    public void report(PageContext page, int offset, int length, String message, Throwable failure) {
        if (offset < 0 || offset > text.length()) return;
        int index = starts.size() - 1;
        while (index > 0 && starts.get(index) > offset) index--;
        SourceUnit unit = units.get(index);
        int local = Math.min(offset - starts.get(index), unit.text().length());
        int line = 1, lineStart = 0;
        for (int i = 0; i < local; i++) if (unit.text().charAt(i) == '\n') { line++; lineStart = i + 1; }
        ScriptDiagnosticApi.report(page.scope(), new ScriptDiagnosticApi.Diagnostic(unit.sourceId(), bundle.revision(),
                ScriptDiagnosticApi.sourceHash(unit.text()), ScriptDiagnosticApi.Severity.ERROR,
                "cnpcscripting:runtime", message, "", Collections.emptyList(), local,
                Math.max(0, Math.min(length, unit.text().length() - local)), line, local - lineStart + 1, failure));
    }

    public void reportLine(PageContext page, int line, int column, String message, Throwable failure) {
        if (line < 1) return;
        int start = 0;
        for (int current = 1; current < line; current++) {
            int end = text.indexOf('\n', start);
            if (end < 0) return;
            start = end + 1;
        }
        int end = text.indexOf('\n', start);
        if (end < 0) end = text.length();
        report(page, Math.min(end, start + Math.max(0, column - 1)), 1, message, failure);
    }
}
