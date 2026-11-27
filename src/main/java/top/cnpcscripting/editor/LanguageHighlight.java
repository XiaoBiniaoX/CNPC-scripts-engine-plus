package top.cnpcscripting.editor;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import top.cnpcplus.api.script.ScriptEditorApi.EditorSource;
import top.cnpcplus.api.script.ScriptEditorApi.HighlightKind;
import top.cnpcplus.api.script.ScriptEditorApi.HighlightSpan;
import top.cnpcplus.api.script.ScriptLanguageApi;
import top.cnpcplus.api.script.ScriptMetadataApi;

/** Text-only lexical classification; CNPCplus owns colors, rendering and diagnostic overlays. */
public final class LanguageHighlight {
    private static final Set<String> LITERALS = Set.of("true", "false", "null", "nil", "None", "True", "False", "undefined", "NaN", "Infinity");
    private LanguageHighlight() {}

    public static List<HighlightSpan> highlight(EditorSource source) {
        var syntax = LanguageSyntax.find(ScriptLanguageApi.engineName(source.effectiveLanguage()));
        var globals = new HashSet<String>();
        ScriptMetadataApi.globals(source.contextId()).forEach(value -> globals.add(value.name()));
        var spans = new ArrayList<HighlightSpan>();
        var matcher = syntax.tokens().matcher(source.text());
        while (matcher.find()) {
            HighlightKind kind;
            if (matcher.group("comment") != null) kind = HighlightKind.COMMENT;
            else if (matcher.group("string") != null) kind = HighlightKind.STRING;
            else if (matcher.group("number") != null) kind = HighlightKind.NUMBER;
            else if (matcher.group("operator") != null) kind = HighlightKind.OPERATOR;
            else {
                String word = matcher.group();
                if (LITERALS.contains(word)) kind = HighlightKind.LITERAL;
                else if (syntax.keywords().contains(word)) kind = HighlightKind.KEYWORD;
                else if (globals.contains(word)) kind = HighlightKind.GLOBAL;
                else if (syntax.builtins().contains(word) || Character.isUpperCase(word.codePointAt(0))) kind = HighlightKind.TYPE;
                else {
                    int next = matcher.end();
                    while (next < source.text().length() && Character.isWhitespace(source.text().charAt(next))) next++;
                    if (next == source.text().length() || source.text().charAt(next) != '(') continue;
                    kind = HighlightKind.FUNCTION;
                }
            }
            spans.add(new HighlightSpan(matcher.start(), matcher.end() - matcher.start(), kind));
        }
        return spans;
    }
}
