package top.cnpcscripting.editor;

import top.cnpcplus.api.script.ScriptEditorApi;
import top.cnpcplus.api.script.ScriptEditorApi.TokenKind;
import top.cnpcplus.api.script.ScriptEditorApi.TokenSpan;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.engine.EventTypes;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Pure-text editor providers, registered on both physical sides without loading GUI classes. */
public final class LanguageEditor {
    private static final Set<String> GLOBALS = Set.of("CNPCPlusMath", "Text", "UI", "WorldQuery", "EntityQuery", "Scheduler", "Cooldown", "log", "dump");
    private static final Set<String> LITERALS = Set.of("true", "false", "null", "nil", "None", "True", "False", "undefined", "NaN", "Infinity");

    private LanguageEditor() {}

    public static void register(LanguageModule module) {
        String id = "cnpcscripting:" + module.extension().substring(1);
        ScriptEditorApi.registerHighlighter(id, Set.of(module.name()), LanguageEditor::highlight);
        ScriptEditorApi.registerTemplates(id, Set.of(module.name()), request -> {
            String text = module.template(request.hook().name(), EventTypes.context(request.carrier())).stripTrailing();
            if (module.extension().equals(".es2024.js") && request.documentText().stripLeading().startsWith("// @module"))
                text = "export " + text;
            int caret;
            if (module.extension().equals(".py")) caret = text.indexOf("pass");
            else {
                caret = text.indexOf('\n') + 1;
                text = text.substring(0, caret) + "    \n" + text.substring(caret);
                caret += 4;
            }
            int indentOffset = (int) text.substring(0, caret).chars().filter(c -> c == '\n').count() * request.lineIndent().length();
            return Optional.of(new ScriptEditorApi.Template(text.replace("\n", "\n" + request.lineIndent()) + "\n", caret + indentOffset));
        });
    }

    private static List<TokenSpan> highlight(ScriptEditorApi.TextRequest request) {
        var syntax = LanguageSyntax.find(request.language());
        String text = request.text();
        var spans = new ArrayList<TokenSpan>();
        var matcher = syntax.tokens().matcher(text);
        while (matcher.find()) {
            TokenKind kind;
            if (matcher.group("comment") != null) {
                kind = TokenKind.COMMENT;
            } else if (matcher.group("string") != null) {
                kind = TokenKind.STRING;
            } else if (matcher.group("number") != null) kind = TokenKind.NUMBER;
            else if (matcher.group("operator") != null) kind = TokenKind.DEFAULT;
            else {
                String word = matcher.group();
                if (LITERALS.contains(word)) kind = TokenKind.NUMBER;
                else if (syntax.keywords().contains(word)) kind = TokenKind.KEYWORD;
                else if (syntax.builtins().contains(word) || GLOBALS.contains(word) || Character.isUpperCase(word.codePointAt(0)))
                    kind = TokenKind.TYPE;
                else {
                    int next = matcher.end();
                    while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
                    if (next == text.length() || text.charAt(next) != '(') continue;
                    kind = TokenKind.FUNCTION;
                }
            }
            spans.add(new TokenSpan(matcher.start(), matcher.end(), kind));
        }
        return spans;
    }
}
