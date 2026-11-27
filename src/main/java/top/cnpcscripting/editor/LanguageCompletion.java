package top.cnpcscripting.editor;

import bin.cnpcplus.api.script.ScriptMetadataApi;
import bin.cnpcplus.api.script.ScriptCompletionApi;
import bin.cnpcplus.api.script.ScriptCompletionApi.Request;
import bin.cnpcplus.api.script.ScriptCompletionApi.Result;
import bin.cnpcplus.api.script.ScriptCompletionApi.Suggestion;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.engine.EventTypes;

import java.lang.reflect.Array;
import java.lang.reflect.Modifier;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** Lightweight lexical completion. Reads metadata, never compiles or evaluates editor text. */
public final class LanguageCompletion {
    private static final class Member {
        private final String name, insert, signature, type;
        private final boolean method;
        Member(String name, String insert, String signature, String type, boolean method) {
            this.name = name; this.insert = insert; this.signature = signature; this.type = type; this.method = method;
        }
        String name() { return name; }
        String insertText() { return insert; }
        String signature() { return signature; }
        String typeName() { return type; }
        boolean method() { return method; }
    }
    private static final String ID = "[\\p{L}_$][\\p{L}\\p{N}_$]*";
    private static final Pattern FUNCTION = Pattern.compile("(?m)^([ \\t]*)(?:(?:public|private|protected|static|final|export|async|local)\\s+)*"
            + "(?:def|function|void|[\\w.$<>\\[\\]]+)\\s+(" + ID + ")\\s*\\(([^\\n)]*)\\)[ \\t]*(?:->[^:\\n]+)?(?::|\\{|(?=\\r?\\n|$))");
    private static final Pattern ARROW = Pattern.compile("\\b(?:const|let|var)\\s+(" + ID + ")\\s*=\\s*(?:async\\s+)?(?:\\(\\s*(" + ID + ")\\s*\\)|(" + ID + "))\\s*=>");
    private static final Pattern ASSIGN = Pattern.compile("(?m)(?<![\\w$.])(?:(?:final\\s+)?[\\w.$<>\\[\\],?]+\\s+)?(" + ID
            + ")(?:\\s*:\\s*[\\w.$\\[\\]]+)?\\s*=(?!=|>)\\s*([^;\\r\\n]+)");
    private static final Pattern JAVA_IMPORT = Pattern.compile("\\bimport\\s+(?!static\\b)([\\w.$]+)(?:\\s+as\\s+(" + ID + "))?");
    private static final Pattern PYTHON_IMPORT = Pattern.compile("(?m)^\\s*from\\s+([\\w.]+)\\s+import\\s+([^\\r\\n]+)");
    private static final Pattern JAVA_CLASS = Pattern.compile("(?:Java\\.type|luajava\\.(?:bindClass|newInstance))\\s*\\(\\s*['\"]([^'\"]+)['\"]");
    private static final Pattern SEGMENT = Pattern.compile(ID);
    private static final Pattern HOOK = Pattern.compile("(" + ID + ")\\s*\\(");

    private static final class Value {
        private final Class<?> type;
        private final String element;
        private final boolean staticOnly;
        private final String nativeType;
        Value(Class<?> type, String element, boolean staticOnly, String nativeType) { this.type = type; this.element = element; this.staticOnly = staticOnly; this.nativeType = nativeType; }
        public Class<?> type() { return type; }
        public String element() { return element; }
        public boolean staticOnly() { return staticOnly; }
        public String nativeType() { return nativeType; }
        static Value java(Class<?> type) { return new Value(type, "", false, ""); }
        static Value nativeValue(String type) { return new Value(null, "", false, type); }
    }
    private static final class Function {
        private final String name;
        private final String parameter;
        private final String parameters;
        private final int start;
        private final int body;
        private final int end;
        Function(String name, String parameter, String parameters, int start, int body, int end) { this.name = name; this.parameter = parameter; this.parameters = parameters; this.start = start; this.body = body; this.end = end; }
        public String name() { return name; }
        public String parameter() { return parameter; }
        public String parameters() { return parameters; }
        public int start() { return start; }
        public int body() { return body; }
        public int end() { return end; }}
    private static final class Choice {
        private final String name;
        private final String insert;
        private final String detail;
        private final boolean method;
        private final int caret;
        Choice(String name, String insert, String detail, boolean method, int caret) { this.name = name; this.insert = insert; this.detail = detail; this.method = method; this.caret = caret; }
        public String name() { return name; }
        public String insert() { return insert; }
        public String detail() { return detail; }
        public boolean method() { return method; }
        public int caret() { return caret; }
        static Choice word(String name, String detail) { return new Choice(name, name, detail, false, name.length()); }
    }

    private LanguageCompletion() {}

    public static void register(LanguageModule module) {
        String key = module.extension().substring(1);
        ScriptCompletionApi.register(module.id(),
                new ScriptCompletionApi.Language(com.google.common.collect.ImmutableSet.of(module.name()), false, false,
                        "", "cnpcscripting.completion." + key,
                        context -> LanguageHighlight.color(context.draftText(), module.name()),
                        (context, hook, indentation) -> {
                            String text = module.template(hook.hookName(), context.contextKind()).replaceFirst("\\s+$", "");
                            if (key.equals("es2021.js") && context.draftText().trim().startsWith("// @module")) text = "export " + text;
                             text = indentation + text.replace("\n", "\n" + indentation) + "\n";
                             if (!context.draftText().isEmpty() && !context.draftText().endsWith("\n")) text = "\n" + text;
                            return new Suggestion(hook.hookName(), text, "", context.draftText().length(),
                                    context.draftText().length(), text.length());
                        }),
                (request, defaults) -> complete(module, request));
    }

    /** CNPC's function sidebar contains full templates after this addon's language conversion. */
    public static String hookName(String hook) {
        if (SEGMENT.matcher(hook).matches()) return hook;
        var matcher = HOOK.matcher(hook);
        return matcher.find() ? matcher.group(1) : "";
    }

    private static Result complete(LanguageModule module, Request request) {
        var syntax = LanguageSyntax.find(module.name());
        String text = request.text();
        int cursor = request.cursor();
        // Appending a sentinel also detects an unfinished string/comment at the caret.
        if (LanguageSyntax.mask(text.substring(0, cursor) + "X", syntax).charAt(cursor) != 'X')
            return new Result(java.util.Arrays.asList(), java.util.Arrays.asList());
        String code = LanguageSyntax.mask(text, syntax);
        boolean python = module.extension().equals(".py");
        boolean lua = module.extension().equals(".lua");
        boolean es = module.extension().equals(".es2021.js");
        List<Function> functions = functions(code, python, lua, es);
        Function active = null;
        for (Function function : functions)
            if (function.body <= cursor && cursor <= function.end && (active == null || function.body >= active.body)) active = function;
        var roots = roots(text, code, cursor, request.context(), active, functions, module);
        int start = cursor, end = cursor;
        while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) start--;
        while (end < code.length() && Character.isJavaIdentifierPart(code.charAt(end))) end++;
        String prefix = code.substring(start, cursor);
        int separator = previous(code, start);
        String access = "";
        int ownerEnd = separator + 1;
        if (separator >= 0 && (code.charAt(separator) == '#' || code.charAt(separator) == '@')
                && separator > 0 && code.charAt(separator - 1) == '.') {
            access = code.substring(separator - 1, separator + 1);
            ownerEnd = separator - 1;
        } else if (separator >= 0 && (code.charAt(separator) == '.' || lua && code.charAt(separator) == ':')) {
            access = code.substring(separator, separator + 1);
            ownerEnd = separator;
            if (ownerEnd > 0 && code.charAt(ownerEnd - 1) == '?') ownerEnd--;
        }

        var choices = new ArrayList<Choice>();
        boolean luaJavaMember = false;
        if (!access.isEmpty()) {
            Value owner = resolve(expressionBefore(text, code, ownerEnd), roots, module);
            choices.addAll(members(owner, access, module));
            luaJavaMember = lua && owner != null && owner.type != null;
        } else if (request.explicit() || !prefix.isEmpty()) {
            String line = code.substring(code.lastIndexOf('\n', start - 1) + 1, start);
            boolean declaration = line.trim().matches("(?:(?:public|private|protected|static|export|async)\\s+)*(?:def|function|void)\\s*");
            for (String hook : request.hooks()) {
                String name = hookName(hook);
                if (name.isEmpty()) continue;
                String template = module.template(name, request.context()).replaceFirst("\\s+$", "");
                if (es && text.replaceFirst("^\\s+", "").startsWith("// @module")) template = "export " + template;
                if (declaration) {
                    choices.add(Choice.word(name, template));
                } else if (line.trim().isEmpty()) {
                    int caret = template.indexOf('\n') + 1;
                    if (python) caret = template.indexOf("pass");
                    else {
                        template = template.substring(0, caret) + "    \n" + template.substring(caret);
                        caret += 4;
                    }
                    choices.add(new Choice(name, template.replace("\n", "\n" + line), template, false,
                            caret + (caret > template.indexOf('\n') ? line.length() : 0)));
                }
            }
            for (Function function : functions)
                choices.add(call(function.name, function.name + "(" + function.parameters + ")", function.parameters.trim().isEmpty()));
            roots.forEach((name, value) -> {
                if (SEGMENT.matcher(name).matches()) choices.add(Choice.word(name, name + " : " + label(value)));
            });
            for (String word : syntax.keywords()) choices.add(Choice.word(word, word));
            for (String word : syntax.builtins()) choices.add(Choice.word(word, module.name() + " : " + word));
            if (!module.extension().equals(".zs")) {
                String print = python || lua || es ? "print" : "println";
                choices.removeIf(choice -> choice.name.equals(print));
                choices.add(call(print, print + "(value)", false));
            }
            if (module.extension().equals(".java") || module.extension().equals(".zs")) {
                choices.add(new Choice("log", "log.apply()", "log.apply(Object)", true, 10));
                choices.add(new Choice("dump", "dump.apply()", "dump.apply(Object)", true, 11));
            } else {
                choices.add(call("log", "log(value)", false));
                choices.add(call("dump", "dump(value)", false));
            }
        }

        var suggestions = new LinkedHashMap<String, Suggestion>();
        String lower = prefix.toLowerCase(Locale.ROOT);
        final String memberAccess = access;
        final boolean luaJava = luaJavaMember;
        final int memberSeparator = separator;
        final int replaceStart = start, replaceEnd = end;
        choices.stream().filter(choice -> choice.name.toLowerCase(Locale.ROOT).startsWith(lower))
                .sorted(Comparator.comparing((Choice choice) -> !choice.name.startsWith(prefix))
                        .thenComparing(Choice::name).thenComparing(Choice::detail))
                .forEach(choice -> {
                    String insert = choice.insert;
                    int caret = choice.caret, from = replaceStart;
                    int following = replaceEnd;
                    while (following < code.length() && (code.charAt(following) == ' ' || code.charAt(following) == '\t')) following++;
                    if (choice.method && following < code.length() && code.charAt(following) == '(') {
                        insert = insert.substring(0, insert.indexOf('('));
                        caret = insert.length();
                    }
                    if (luaJava && memberAccess.equals(".") && choice.method) {
                        from = memberSeparator;
                        insert = ":" + insert;
                        caret++;
                    }
                    suggestions.putIfAbsent(choice.name + "\0" + insert + "\0" + choice.detail,
                            new Suggestion(choice.detail.split("\\R", 2)[0], insert, choice.detail, from, replaceEnd, caret));
                });
        return new Result(new ArrayList<>(suggestions.values()), signatures(text, code, cursor, roots, functions, module));
    }

    private static List<Function> functions(String code, boolean python, boolean lua, boolean es) {
        var result = new ArrayList<Function>();
        var matcher = FUNCTION.matcher(code);
        while (matcher.find()) {
            if (python && code.charAt(matcher.end() - 1) != ':') continue;
            if (lua && !code.substring(matcher.start(), matcher.end()).replaceFirst("^\\s+", "").matches("(?:local\\s+)?function\\b[\\s\\S]*")) continue;
            int end = code.length();
            if (python || lua) {
                // ponytail: Lua block scope uses conventional indentation; a full Lua parser is needed for unindented nested blocks.
                var nextLine = Pattern.compile("(?m)^[ \\t]*\\S").matcher(code);
                nextLine.region(matcher.end(), code.length());
                while (nextLine.find()) {
                    int indent = nextLine.end() - nextLine.start() - 1;
                    if (indent <= matcher.group(1).length()) { end = nextLine.start(); break; }
                }
            } else {
                int brace = matcher.end() - 1;
                if (code.charAt(brace) != '{') continue;
                int close = closing(code, brace, '{', '}');
                if (close >= 0) end = close;
            }
            String parameter = matcher.group(3).split(",", 2)[0].trim().split(":", 2)[0].trim();
            var name = Pattern.compile(ID + "$").matcher(parameter);
            result.add(new Function(matcher.group(2), name.find() ? name.group() : "event", matcher.group(3).trim(), matcher.start(), matcher.end(), end));
        }
        if (es) {
            matcher = ARROW.matcher(code);
            while (matcher.find()) {
                int body = matcher.end();
                while (body < code.length() && Character.isWhitespace(code.charAt(body))) body++;
                int end = body < code.length() && code.charAt(body) == '{' ? closing(code, body, '{', '}') : code.indexOf('\n', body);
                String parameter = matcher.group(2) == null ? matcher.group(3) : matcher.group(2);
                result.add(new Function(matcher.group(1), parameter, parameter, matcher.start(), body, end < 0 ? code.length() : end));
            }
        }
        return result;
    }

    private static Map<String, Value> roots(String text, String code, int cursor, String context, Function active,
                                            List<Function> functions, LanguageModule module) {
        var roots = new LinkedHashMap<String, Value>();
        var metadata = new ScriptMetadataApi.MetadataContext(context, module.id(), java.util.Collections.emptySet());
        for (var global : ScriptMetadataApi.globals(metadata))
            if (!ScriptMetadataApi.UNKNOWN.equals(global.typeName())) roots.put(global.name(), javaType(global.typeName(), false));
        roots.put("log", Value.java(java.util.function.Function.class));
        roots.put("dump", Value.java(java.util.function.Function.class));
        String hook = active == null ? "init" : active.name;
        String eventType = EventTypes.name(hook, context);
        Value event = javaType(eventType, false);
        String eventName = active == null ? "event" : active.parameter;
        if (event != null) roots.put(eventName, event);
        if (context.equals("BlockEvent") || context.equals("BlockDoorEvent") || context.equals("block") || context.equals("door"))
            roots.put(eventName + ".block", javaType("noppes.npcs.api.block."
                    + (context.equals("BlockDoorEvent") || context.equals("door") ? "IBlockScriptedDoor" : "IBlockScripted"), false));

        var imports = JAVA_IMPORT.matcher(code);
        while (imports.find()) {
            Value type = javaType(imports.group(1), true);
            if (type != null) roots.put(imports.group(2) == null ? type.type.getSimpleName() : imports.group(2), type);
        }
        imports = PYTHON_IMPORT.matcher(code);
        while (imports.find()) {
            for (String imported : imports.group(2).split(",")) {
                String[] parts = imported.trim().split("\\s+as\\s+", 2);
                Value type = javaType(imports.group(1) + "." + parts[0], true);
                if (type != null) roots.put(parts.length == 2 ? parts[1] : parts[0], type);
            }
        }
        for (String name : new String[]{"System", "String", "Object", "Math", "Integer", "Long", "Double", "Boolean", "Runnable"}) {
            if (module.extension().equals(".java") || module.extension().equals(".groovy"))
                roots.putIfAbsent(name, javaType("java.lang." + name, true));
        }
        if (module.extension().equals(".es2021.js"))
            for (String name : new String[]{"Object", "Array", "Promise", "Math", "JSON", "Map", "Set", "Java", "console"})
                roots.putIfAbsent(name, Value.nativeValue("js." + name));
        if (module.extension().equals(".lua"))
            for (String name : new String[]{"math", "string", "table", "luajava"}) roots.putIfAbsent(name, Value.nativeValue("lua." + name));
        if (module.extension().equals(".java") || module.extension().equals(".groovy")) roots.put("out", Value.java(java.io.PrintWriter.class));
        var assignments = ASSIGN.matcher(code.substring(0, cursor));
        while (assignments.find()) {
            boolean visible = true;
            for (Function function : functions)
                if (function != active && assignments.start() >= function.start && assignments.start() <= function.end) visible = false;
            if (!visible) continue;
            Value value = resolve(text.substring(assignments.start(2), assignments.end(2)), roots, module);
            roots.put(assignments.group(1), value == null ? Value.nativeValue("?") : value);
        }
        roots.values().removeIf(java.util.Objects::isNull);
        return roots;
    }

    private static Value resolve(String expression, Map<String, Value> roots, LanguageModule module) {
        String text = expression.trim().replaceFirst("^(?:return|throw|await|new)\\s+", "");
        String code = LanguageSyntax.mask(text, LanguageSyntax.find(module.name()));
        Value value;
        int i;
        var imported = JAVA_CLASS.matcher(text);
        if (imported.lookingAt()) {
            value = javaType(imported.group(1), !text.startsWith("luajava.newInstance"));
            int close = closing(code, code.indexOf('('), '(', ')');
            if (close < 0) return null;
            i = close + 1;
        } else if (text.startsWith("Java<")) {
            i = text.indexOf('>') + 1;
            if (i == 0) return null;
            value = javaType(text.substring(5, i - 1), true);
        } else if (text.startsWith("\"") || text.startsWith("'") || text.startsWith("`")) {
            return module.extension().equals(".es2021.js") ? Value.nativeValue("js.string") : Value.java(String.class);
        } else if (module.extension().equals(".py") && text.startsWith("[")) {
            return Value.nativeValue("py.list");
        } else if (module.extension().equals(".py") && text.startsWith("{")) {
            return Value.nativeValue("py.dict");
        } else if (module.extension().equals(".es2021.js") && text.startsWith("[")) {
            return Value.nativeValue("js.array");
        } else {
            var root = SEGMENT.matcher(code);
            if (!root.lookingAt()) return null;
            value = roots.get(root.group());
            i = root.end();
        }
        while (value != null && i < code.length()) {
            while (i < code.length() && Character.isWhitespace(code.charAt(i))) i++;
            if (i == code.length()) return value;
            if (code.charAt(i) == '<' && value.staticOnly) {
                int close = closing(code, i, '<', '>');
                if (close < 0) return null;
                i = close + 1;
                continue;
            }
            if (code.charAt(i) == '(' && value.staticOnly) {
                int close = closing(code, i, '(', ')');
                if (close < 0) return null;
                value = new Value(value.type, value.element, false, "");
                i = close + 1;
                continue;
            }
            if (code.charAt(i) == '[') {
                int close = closing(code, i, '[', ']');
                if (close < 0) return null;
                value = value.type != null && value.type.isArray() ? Value.java(value.type.getComponentType()) : javaType(value.element, false);
                i = close + 1;
                continue;
            }
            if (code.charAt(i) == '?') i++;
            if (i >= code.length() || code.charAt(i) != '.' && code.charAt(i) != ':') return value;
            int accessStart = i++;
            if (i < code.length() && (code.charAt(i) == '#' || code.charAt(i) == '@')) i++;
            String access = code.substring(accessStart, i);
            var member = SEGMENT.matcher(code).region(i, code.length());
            if (!member.lookingAt()) return null;
            String name = member.group();
            i = member.end();
            while (i < code.length() && Character.isWhitespace(code.charAt(i))) i++;
            boolean call = i < code.length() && code.charAt(i) == '(';
            int args = -1;
            if (call) {
                int close = closing(code, i, '(', ')');
                if (close < 0) return null;
                args = argumentCount(code.substring(i + 1, close));
                i = close + 1;
            }
            Value contextual = roots.get(code.substring(0, member.end()).replaceAll("\\s+", ""));
            if (!call && contextual != null) { value = contextual; continue; }
            if (call && name.equals("get") && value.type != null && List.class.isAssignableFrom(value.type)
                    && !value.element.isEmpty() && value.nativeType.isEmpty()) {
                value = javaType(value.element, false);
                continue;
            }
            Value next = null;
            for (Member entry : javaMembers(value, access, module)) {
                if (!entry.name().equals(name) || entry.method() != call) continue;
                if (call && argumentCount(entry.signature().substring(entry.signature().indexOf('(') + 1,
                        entry.signature().indexOf(')'))) != args) continue;
                Value resolved = javaType(entry.typeName(), false);
                if (next != null && !next.equals(resolved)) return null;
                next = resolved;
            }
            if (next != null && module.extension().equals(".py") && call && value.type != null
                    && (value.type.getName().startsWith("noppes.npcs.api.") || value.type.getName().startsWith("bin.cnpcplus.script.tools."))) {
                String nativeType = next.type.isArray() || Iterable.class.isAssignableFrom(next.type) ? "py.list"
                        : Map.class.isAssignableFrom(next.type) ? "py.dict" : "";
                next = new Value(next.type, next.element, false, nativeType);
            }
            value = next;
        }
        return value;
    }

    private static List<Choice> members(Value owner, String access, LanguageModule module) {
        var choices = new ArrayList<Choice>();
        if (owner == null) return choices;
        String nativeType = owner.nativeType;
        if (module.extension().equals(".py") && owner.type != null && !owner.staticOnly) {
            if (owner.type == String.class) nativeType = "py.str";
        }
        if (!nativeType.isEmpty()) {
            String entries = switch (nativeType) {
                case "py.str" -> "upper() lower() strip() split(separator) replace(old,new) startswith(prefix) endswith(suffix) join(iterable) format(values)";
                case "py.list" -> "append(value) extend(iterable) insert(index,value) pop(index) remove(value) clear() copy() count(value) index(value) reverse() sort()";
                case "py.dict" -> "get(key,default) keys() values() items() update(mapping) pop(key) setdefault(key,default) clear() copy()";
                case "lua.math" -> "abs(value) min(values) max(values) floor(value) ceil(value) sqrt(value) random(min,max) sin(value) cos(value) pi";
                case "lua.string" -> "len(text) sub(text,start,end) format(format,values) find(text,pattern) gsub(text,pattern,replacement) lower(text) upper(text)";
                case "lua.table" -> "insert(table,value) remove(table,index) concat(table,separator) sort(table,compare) unpack(table)";
                case "lua.luajava" -> "bindClass(name) newInstance(name,args) createProxy(interface,methods) new(class,args)";
                case "js.Java" -> "type(name)";
                case "js.console" -> "log(values) warn(values) error(values) info(values)";
                case "js.Object" -> "keys(object) values(object) entries(object) fromEntries(entries) assign(target,source) freeze(object)";
                case "js.Array" -> "from(iterable) of(values) isArray(value)";
                case "js.Promise" -> "resolve(value) reject(reason) all(promises) allSettled(promises) any(promises) race(promises)";
                case "js.Math" -> "abs(value) min(values) max(values) floor(value) ceil(value) round(value) random() sqrt(value) PI";
                case "js.JSON" -> "parse(text) stringify(value)";
                case "js.Map" -> "";
                case "js.string" -> "length charAt(index) includes(text) startsWith(text) endsWith(text) indexOf(text) replace(search,replacement) replaceAll(search,replacement) slice(start,end) split(separator) trim() toLowerCase() toUpperCase()";
                case "js.array" -> "length push(value) pop() shift() unshift(value) slice(start,end) splice(start,count) map(callback) filter(callback) find(callback) forEach(callback) reduce(callback,initial) includes(value) join(separator) sort(compare)";
                default -> "";
            };
            for (String entry : entries.split(" ")) {
                if (entry.isEmpty()) continue;
                int open = entry.indexOf('(');
                choices.add(open < 0 ? Choice.word(entry, entry) : call(entry.substring(0, open), entry, entry.endsWith("()")));
            }
            return choices;
        }
        for (Member entry : javaMembers(owner, access, module)) {
            if (access.equals(":") && !entry.method()) continue;
            choices.add(entry.method() ? call(entry.name(), entry.signature(), entry.insertText().endsWith("()"))
                    : Choice.word(entry.name(), entry.signature()));
        }
        return choices;
    }

    private static List<Member> javaMembers(Value value, String access, LanguageModule module) {
        if (value.type == null) return java.util.Arrays.asList();
        if (access.equals(".#") && !module.extension().equals(".zs") || access.equals(".@") && !module.extension().equals(".groovy")) return java.util.Arrays.asList();
        boolean privateAccess = access.equals(".#") && module.extension().equals(".zs");
        boolean fieldsOnly = access.equals(".@") && module.extension().equals(".groovy");
        var result = new ArrayList<Member>();
        if (privateAccess || fieldsOnly) {
            for (Class<?> type = value.type; type != null && type != Object.class; type = type.getSuperclass()) {
                for (var field : type.getDeclaredFields()) {
                    if (field.isSynthetic() || value.staticOnly && !Modifier.isStatic(field.getModifiers())) continue;
                    result.add(new Member(field.getName(), field.getName(), field.getName() + " : " + field.getGenericType().getTypeName()
                            + (Modifier.isFinal(field.getModifiers()) ? " [final]" : ""), field.getGenericType().getTypeName(), false));
                }
                if (privateAccess) for (var method : type.getDeclaredMethods()) {
                    if (method.isSynthetic() || method.isBridge() || value.staticOnly && !Modifier.isStatic(method.getModifiers())) continue;
                    result.add(methodMember(method));
                }
            }
            return result;
        }
        for (ScriptCompletionApi.Member metadata : ScriptCompletionApi.members(value.type)) {
            Member member = new Member(metadata.name(), metadata.insertText(), metadata.signature(), metadata.typeName(), metadata.method());
            // Getter aliases describe ES5 metadata; only Groovy supplies bean properties here.
            if (!module.extension().equals(".groovy") && !member.method() && member.signature().contains(" [")) continue;
            if (value.staticOnly) {
                if (member.method() || java.util.Arrays.stream(value.type.getFields()).noneMatch(field ->
                        field.getName().equals(member.name()) && Modifier.isStatic(field.getModifiers()))) continue;
            }
            result.add(member);
        }
        if (value.staticOnly) for (Method method : value.type.getMethods()) {
            if (Modifier.isStatic(method.getModifiers()) && !method.isSynthetic() && !method.isBridge()) result.add(methodMember(method));
        }
        return result;
    }

    private static Member methodMember(Method method) {
        String parameters = String.join(", ", java.util.Arrays.stream(method.getGenericParameterTypes())
                .map(type -> type.getTypeName().replaceAll("(?:[a-zA-Z_$][\\w$]*\\.)+", "").replace('$', '.')).collect(java.util.stream.Collectors.toList()));
        return new Member(method.getName(), method.getName() + (method.getParameterCount() == 0 ? "()" : "("),
                method.getName() + "(" + parameters + ") : " + method.getGenericReturnType().getTypeName(),
                method.getGenericReturnType().getTypeName(), true);
    }

    private static List<String> signatures(String text, String code, int cursor, Map<String, Value> roots,
                                            List<Function> functions, LanguageModule module) {
        int level = 0;
        for (int i = cursor - 1; i >= 0; i--) {
            char c = code.charAt(i);
            if (c == ')') level++;
            if (c != '(' || level-- > 0) continue;
            int end = previous(code, i) + 1, start = end;
            while (start > 0 && Character.isJavaIdentifierPart(code.charAt(start - 1))) start--;
            int separator = previous(code, start);
            String access = ".";
            if (separator > 0 && (code.charAt(separator) == '#' || code.charAt(separator) == '@')) {
                access = code.substring(separator - 1, separator + 1);
                separator--;
            }
            String name = code.substring(start, end);
            if (separator < 0 || code.charAt(separator) != '.' && code.charAt(separator) != ':') {
                var matches = functions.stream().filter(function -> function.name.equals(name))
                        .map(function -> function.name + "(" + function.parameters + ")").distinct().collect(java.util.stream.Collectors.toList());
                return matches.isEmpty() && com.google.common.collect.ImmutableSet.of("print", "println", "log", "dump").contains(name)
                        ? java.util.Arrays.asList(name + "(value)") : matches;
            }
            Value owner = resolve(expressionBefore(text, code, separator), roots, module);
            return members(owner, access, module).stream().filter(choice -> choice.method && choice.name.equals(name))
                    .map(Choice::detail).distinct().collect(java.util.stream.Collectors.toList());
        }
        return java.util.Arrays.asList();
    }

    private static Choice call(String name, String signature, boolean empty) {
        return new Choice(name, name + "()", signature, true, name.length() + (empty ? 2 : 1));
    }

    private static Value javaType(String name, boolean staticOnly) {
        String type = name.trim();
        if (type.isEmpty()) return null;
        if (type.endsWith("[]")) {
            Value component = javaType(type.substring(0, type.length() - 2), false);
            return component == null ? null : new Value(Array.newInstance(component.type, 0).getClass(), "", staticOnly, "");
        }
        type = type.replaceFirst("^\\? extends ", "");
        String element = "";
        int generic = type.indexOf('<');
        if (generic >= 0) {
            if (type.endsWith(">")) element = type.substring(generic + 1, type.length() - 1).split(",", 2)[0].trim();
            type = type.substring(0, generic);
        }
        Class<?> primitive = switch (type) {
            case "boolean" -> boolean.class; case "byte" -> byte.class; case "short" -> short.class;
            case "int" -> int.class; case "long" -> long.class; case "float" -> float.class;
            case "double" -> double.class; case "char" -> char.class; case "void" -> void.class;
            default -> null;
        };
        if (primitive != null) return new Value(primitive, element, staticOnly, "");
        // Try canonical nested-class names without initializing any class.
        while (true) {
            try {
                return new Value(Class.forName(type, false, LanguageCompletion.class.getClassLoader()), element, staticOnly, "");
            } catch (ClassNotFoundException missing) {
                int dot = type.lastIndexOf('.');
                if (dot < 0) return null;
                type = type.substring(0, dot) + '$' + type.substring(dot + 1);
            } catch (LinkageError unavailable) {
                return null;
            }
        }
    }

    private static String label(Value value) {
        return value.type == null ? value.nativeType : value.type.getSimpleName();
    }

    private static int previous(String code, int end) {
        int i = end - 1;
        while (i >= 0 && (code.charAt(i) == ' ' || code.charAt(i) == '\t')) i--;
        return i;
    }

    private static int closing(String code, int start, char open, char close) {
        int level = 0;
        for (int i = start; i < code.length(); i++) {
            if (code.charAt(i) == open) level++;
            if (code.charAt(i) == close && --level == 0) return i;
        }
        return -1;
    }

    private static String expressionBefore(String text, String code, int end) {
        int nesting = 0, i = end - 1;
        for (; i >= 0; i--) {
            char c = code.charAt(i);
            if (c == ')' || c == ']') nesting++;
            else if (c == '(' || c == '[') { if (nesting == 0) break; nesting--; }
            else if (nesting == 0 && !(Character.isJavaIdentifierPart(c) || ".:#@?<> \t".indexOf(c) >= 0)) break;
        }
        return text.substring(i + 1, end).trim().replaceFirst("^(?:return|throw|await)\\s+", "");
    }

    private static int argumentCount(String text) {
        if (text.trim().isEmpty()) return 0;
        int count = 1, level = 0;
        for (char c : text.toCharArray()) {
            if (c == '(' || c == '[' || c == '{' || c == '<') level++;
            if (c == ')' || c == ']' || c == '}' || c == '>') level--;
            if (c == ',' && level == 0) count++;
        }
        return count;
    }
}
