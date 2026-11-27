package top.cnpcscripting.editor;

import java.util.Map;
import java.util.Set;
import java.util.Locale;
import java.util.regex.Pattern;

/** Shared text-only lexical profiles for coloring and completion. No engine or GUI dependency. */
public final class LanguageSyntax {
    private static final String QUOTED = "\"(?:\\\\[\\s\\S]|[^\"\\\\\\r\\n])*(?:\"|$)|'(?:\\\\[\\s\\S]|[^'\\\\\\r\\n])*(?:'|$)";
    private static final String TRIPLE = "\"\"\"[\\s\\S]*?(?:\"\"\"|$)|'''[\\s\\S]*?(?:'''|$)|";
    private static final String C_COMMENT = "/\\*[\\s\\S]*?(?:\\*/|$)|//[^\\r\\n]*";
    private static final String NUMBER = "(?:0[xX][\\da-fA-F_]+(?:\\.[\\da-fA-F_]+)?(?:[pP][+-]?[\\d_]+)?|0[bB][01_]+|0[oO][0-7_]+|(?:[\\d][\\d_]*(?:\\.[\\d_]*)?|\\.[\\d_]+)(?:[eE][+-]?[\\d_]+)?)[nNfFdDlLgG]?";

    public record Syntax(Pattern tokens, Set<String> keywords, Set<String> builtins, String palette) {
        Syntax(String comments, String strings, String keywords, String builtins, String palette) {
            this(Pattern.compile("(?<comment>" + comments + ")|(?<string>" + strings + ")|(?<number>" + NUMBER
                            + ")|(?<word>[\\p{L}_$][\\p{L}\\p{N}_$]*)|(?<operator>[+*/%=!<>?:&|^~.@#-]+)"),
                    Set.of(keywords.split(" ")), Set.of(builtins.split(" ")), palette);
        }
    }

    // Legacy palette metadata: keyword/string/number/type/callable/operator.
    // Public editor providers return TokenKind; CNPCplus now owns the visible theme.
    private static final Map<String, Syntax> SYNTAX = Map.of(
            "Python 3.15", new Syntax("#[^\\r\\n]*", TRIPLE + QUOTED,
                    "and as assert async await break case class continue def del elif else except finally for from global if import in is lambda match nonlocal not or pass raise return try type while with yield",
                    "self cls print len range str int float bool list dict set tuple object super enumerate zip getattr setattr isinstance None True False", "dabe97"),
            "Java", new Syntax(C_COMMENT, "\"\"\"[\\s\\S]*?(?:\"\"\"|$)|" + QUOTED,
                    "abstract assert boolean break byte case catch char class const continue default do double else enum extends final finally float for if implements import instanceof int interface long native new package private protected public record return sealed short static strictfp super switch synchronized this throw throws transient try var void volatile while yield permits non-sealed",
                    "String Object System Math Integer Long Double Boolean Character Runnable Override true false null", "9a6be7"),
            "Groovy 4.x", new Syntax(C_COMMENT, TRIPLE + QUOTED + "|`(?:\\\\[\\s\\S]|[^`\\\\])*`",
                    "as assert abstract boolean break byte case catch char class continue def default do double else enum extends final finally float for if implements import in instanceof int interface long native new package private protected public return short static super switch synchronized this throw throws trait transient try var void volatile while",
                    "it owner delegate thisObject println print Expando Closure String Object List Map Set true false null", "d6bae7"),
            "Zergatul", new Syntax(C_COMMENT, QUOTED,
                    "abstract as async await base bool boolean break catch char class constructor continue else extension false finally float float32 float64 for foreach if in int int8 int16 int32 int64 is let long new override private protected public ref return static string this throw true try typealias virtual void while",
                    "Java boolean double long Object System", "bad9e7"),
            "Lua 5.2 (LuaJ)", new Syntax("--\\[(?<commentEquals>=*)\\[[\\s\\S]*?(?:\\]\\k<commentEquals>\\]|$)|--[^\\r\\n]*",
                    "\\[(?<stringEquals>=*)\\[[\\s\\S]*?(?:\\]\\k<stringEquals>\\]|$)|" + QUOTED,
                    "and break do else elseif end for function goto if in local not or repeat return then until while",
                    "self print pairs ipairs type tostring tonumber require luajava math string table coroutine io os package debug nil true false", "6adbe7"),
            "ES2024 (GraalJS)", new Syntax(C_COMMENT, QUOTED + "|`(?:\\\\[\\s\\S]|[^`\\\\])*(?:`|$)",
                    "async await break case catch class const continue debugger default delete do else export extends finally for from function get if import in instanceof let new of return set static super switch this throw try typeof var void while with yield",
                    "Java console print Object Array Map Set WeakMap WeakSet Promise Symbol BigInt Number String Boolean RegExp Date JSON Math Reflect Proxy ArrayBuffer Uint8Array true false null undefined NaN Infinity", "da6b97")
    );

    private LanguageSyntax() {}

    public static Syntax find(String language) {
        String key = language.strip().toLowerCase(Locale.ROOT);
        return SYNTAX.entrySet().stream().filter(entry -> entry.getKey().toLowerCase(Locale.ROOT).equals(key))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }

    /** Preserve UTF-16 positions/newlines; retain a literal placeholder so empty strings still count as arguments. */
    public static String mask(String text, Syntax syntax) {
        char[] code = text.toCharArray();
        var matcher = syntax.tokens().matcher(text);
        while (matcher.find()) {
            if (matcher.group("comment") == null && matcher.group("string") == null) continue;
            for (int i = matcher.start(); i < matcher.end(); i++)
                if (code[i] != '\n' && code[i] != '\r') code[i] = ' ';
            if (matcher.group("string") != null) code[matcher.start()] = '0';
        }
        return new String(code);
    }
}
