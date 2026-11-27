package top.cnpcscripting.editor;

import bin.cnpcplus.api.script.ScriptCompletionApi.SyntaxCategory;
import bin.cnpcplus.api.script.ScriptCompletionApi.TextSpan;
import java.util.ArrayList;
import java.util.List;

/** Text-only provider; the host applies its palette and diagnostic overlays. */
public final class LanguageHighlight {
    private LanguageHighlight() {}
    public static List<TextSpan> color(String text, String language) {
        var syntax = LanguageSyntax.find(language);
        List<TextSpan> result = new ArrayList<>();
        var matcher = syntax.tokens().matcher(text);
        while (matcher.find()) {
            SyntaxCategory category;
            if (matcher.group("comment") != null) category = SyntaxCategory.COMMENT;
            else if (matcher.group("string") != null) category = SyntaxCategory.STRING;
            else if (matcher.group("number") != null) category = SyntaxCategory.NUMBER;
            else if (matcher.group("operator") != null) category = SyntaxCategory.OPERATOR;
            else if (syntax.keywords().contains(matcher.group())) category = SyntaxCategory.KEYWORD;
            else if (syntax.builtins().contains(matcher.group()) || Character.isUpperCase(matcher.group().codePointAt(0))) category = SyntaxCategory.TYPE;
            else {
                int next = matcher.end();
                while (next < text.length() && Character.isWhitespace(text.charAt(next))) next++;
                if (next == text.length() || text.charAt(next) != '(') continue;
                category = SyntaxCategory.FUNCTION;
            }
            result.add(new TextSpan(matcher.start(), matcher.end(), category));
        }
        return result;
    }
}
