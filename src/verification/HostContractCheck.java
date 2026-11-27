package verification;

import bin.cnpcplus.api.script.*;
import java.io.StringWriter;
import java.util.*;
import java.util.function.Function;
import java.util.function.Consumer;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.engine.RuntimeSource;
import top.cnpcscripting.groovy.GroovyLanguage;
import top.cnpcscripting.javaengine.JavaLanguage;
import top.cnpcscripting.lua.LuaLanguage;
import top.cnpcscripting.es2021.Es2021Language;
import top.cnpcscripting.python.PythonLanguage;

/** Development contract checks; not a substitute for a production Forge server. */
public final class HostContractCheck {
    public static final class MetadataFixture {
        static { System.setProperty("engineplus.metadata.initialized", "bad"); }
        public List<String> names;
        public String[] words;
        public static int shared;
        public static String staticValue() { return ""; }
        public String instanceValue() { return ""; }
    }
    public static final class Reentry implements Runnable {
        ScriptRuntime runtime;
        PageContext context;
        Map<String, Object> globals;
        @Override public void run() {
            try { invoke(runtime, context, globals, "inner", "inner"); }
            catch (Exception error) { throw new RuntimeException(error); }
        }
    }
    private static boolean invoke(ScriptRuntime runtime, PageContext page, Map<String, Object> globals, String name, Object event) throws Exception {
        Map<String, Object> bindings = new HashMap<>(globals);
        bindings.put("event", event);
        bindings.put("token", event);
        return runtime.invoke(new InvocationContext(page, InvocationContext.Kind.HOOK, name, event, bindings));
    }
    public static void main(String[] args) throws Exception {
        top.cnpcscripting.CnpcScripting.pythonExecutable = args[0];
        LanguageModule[] modules = {new JavaLanguage(), new GroovyLanguage(), new LuaLanguage(), new Es2021Language(), new PythonLanguage()};
        String[] code = {
            "public void inner(Object arg) { if (!arg.equals(token)) throw new AssertionError(); }\npublic void outer(Object arg) { if (!arg.equals(token)) throw new AssertionError(); bridge.run(); if (!arg.equals(token)) throw new AssertionError(); log.apply(\"outer\"); }",
            "assert !binding.hasVariable('event')\ndef inner(arg) { assert event == arg; assert token == arg }\ndef outer(arg) { assert token == arg; bridge.run(); assert event == arg; assert token == arg; log.apply('outer') }",
            "assert(event == nil)\nfunction inner(arg) assert(event == arg and token == arg) end\nfunction outer(arg) assert(token == arg); bridge:run(); assert(event == arg and token == arg); log('outer') end",
            "if (typeof event !== 'undefined') throw new Error('load event');\nfunction inner(arg) { if (event !== arg || token !== arg) throw new Error('inner'); }\nfunction outer(arg) { if (token !== arg) throw new Error('stale binding'); bridge.run(); if (event !== arg || token !== arg) throw new Error('lost outer bindings'); log('outer'); }",
            "assert 'event' not in globals()\ndef inner(arg):\n    assert event == arg and token == arg\ndef outer(arg):\n    assert token == arg\n    bridge.run()\n    assert event == arg and token == arg\n    log('outer')"
        };
        code[4] += "\ndef retain(arg):\n    global saved\n    saved = bridge\ndef verify(arg):\n    try:\n        saved.run()\n    except RuntimeError as error:\n        assert 'expired' in str(error)\n    else:\n        raise AssertionError('stale Java handle accepted')";
        for (boolean consumer : new boolean[]{false, true}) {
        for (int i = 0; i < modules.length; i++) {
            StringWriter out = new StringWriter();
            List<AutoCloseable> resources = new ArrayList<>();
            ScriptScope scope = new ScriptScope() {
                public boolean isAlive() { return true; }
                public void manage(AutoCloseable resource) { resources.add(resource); }
            };
            SourceBundle source = new SourceBundle(new SourceUnit("main", "main", code[i]), Collections.emptyList(), 4);
            ScriptPage handle = new ScriptPage() {
                public String contextKind() { return "npc"; }
                public String languageOverride() { return ""; }
                public String effectiveLanguageId() { return "verification"; }
                public SourceBundle source() { return source; }
                public long generation() { return 1; }
                public boolean isPresent() { return true; }
                public void setLanguageOverride(String id) { throw new UnsupportedOperationException(); }
                public void reload() { throw new UnsupportedOperationException(); }
            };
            PageContext page = new PageContext(handle, scope, out, out, HostContractCheck.class.getClassLoader());
            Reentry bridge = new Reentry();
            bridge.context = page;
            Map<String, Object> globals = new HashMap<>();
            globals.put("bridge", bridge);
            globals.put("token", "load");
            globals.put("log", consumer ? (Consumer<Object>) value -> out.write(value.toString())
                    : (Function<Object, Void>) value -> { out.write(value.toString()); return null; });
            globals.put("dump", (Function<Object, String>) String::valueOf);
            bridge.globals = globals;
            try (ScriptRuntime runtime = modules[i].createRuntime(page)) {
                bridge.runtime = runtime;
                runtime.load(source, globals);
                if (!invoke(runtime, page, globals, "outer", "outer")) throw new AssertionError("missing outer");
                if (invoke(runtime, page, globals, "absent", null)) throw new AssertionError("missing hook returned true");
                if (!out.toString().contains("outer")) throw new AssertionError("log lost");
                if (i == 4) {
                    if (resources.size() != 1) throw new AssertionError("Python process not scope-managed");
                    invoke(runtime, page, globals, "retain", null);
                    invoke(runtime, page, globals, "verify", null);
                }
            } finally {
                Collections.reverse(resources);
                for (AutoCloseable resource : resources) resource.close();
            }
            System.out.println("HOST_RUNTIME_PASS " + modules[i].name() + (consumer ? " Consumer" : " Function"));
        }
        }
        SourceBundle linked = new SourceBundle(new SourceUnit("main", "main", "a"),
                Collections.singletonList(new SourceUnit("linked", "linked", "b")), 3);
        if (!new RuntimeSource(linked).text().equals("a\nb")) throw new AssertionError("source order");
        top.cnpcscripting.engine.Languages.register();
        ScriptMetadataApi.TypeInfo info = ScriptMetadataApi.describeType("verification.HostContractCheck$MetadataFixture");
        if (!"SUCCESS".equals(info.status()) || System.getProperty("engineplus.metadata.initialized") != null)
            throw new AssertionError("metadata initialized fixture");
        if (info.members().stream().noneMatch(member -> member.name().equals("names")
                && member.typeName().equals("UNKNOWN") && member.genericSignature().contains("java.lang.String")))
            throw new AssertionError("generic metadata");
        if (info.members().stream().noneMatch(member -> member.name().equals("words") && member.typeName().startsWith("[L"))
                || info.members().stream().noneMatch(member -> member.name().equals("staticValue") && member.staticMember())
                || !"NOT_FOUND".equals(ScriptMetadataApi.describeType("verification.NoSuchType").status()))
            throw new AssertionError("array/static/unknown metadata");
        String[] drafts = {"public void interact(Object event) { event.npc.sa }", "def interact(event) { event.npc.sa }",
                "function interact(event)\n    event.npc.sa\nend", "function interact(event) { event.npc.sa; }",
                "def interact(event):\n    event.npc.sa"};
        for (int i = 0; i < modules.length; i++) {
            LanguageModule module = modules[i];
            if (!ScriptHostApi.runtimeLanguageId(module.name()).get().equals(module.id())
                    || !ScriptCompletionApi.supports(module.id())) throw new AssertionError("language alias " + module.name());
            String draft = drafts[i];
            int caret = draft.indexOf(".sa") + 3;
            ScriptCompletionApi.Result completion = ScriptCompletionApi.complete(new ScriptCompletionApi.Request(
                    draft, caret, module.id(), "npc", Collections.singletonList("interact"), true));
            if (!completion.error().isEmpty() || completion.suggestions().stream().noneMatch(s -> s.insertText().contains("say(")))
                throw new AssertionError("completion " + module.name() + " " + completion.error());
            SourceBundle bundle = new SourceBundle(new SourceUnit("main", "main", draft), Collections.emptyList(), 7);
            ScriptMetadataApi.MetadataContext metadata = new ScriptMetadataApi.MetadataContext("npc", module.id(), Collections.emptySet());
            EditorContext editor = new EditorContext(null, bundle, 7, module.id(), "npc", metadata);
            ScriptCompletionApi.ColoringResult color = ScriptCompletionApi.color(editor);
            if (!color.error().isEmpty() || color.spans().isEmpty()) throw new AssertionError("color " + module.name());
            int previousEnd = 0;
            for (ScriptCompletionApi.TextSpan span : color.spans()) {
                if (span.start() < previousEnd || span.end() <= span.start() || span.end() > draft.length())
                    throw new AssertionError("color span " + module.name());
                previousEnd = span.end();
            }
            ScriptMetadataApi.HookInfo hook = ScriptMetadataApi.hooks(metadata).stream()
                    .filter(h -> h.hookName().equals("interact")).findFirst().get();
            ScriptCompletionApi.TemplateResult template = ScriptCompletionApi.templateResult(editor, hook, "    ");
            ScriptCompletionApi.Suggestion suggestion = template.suggestion();
            if (!template.error().isEmpty() || suggestion == null || suggestion.start() != draft.length()
                    || suggestion.end() != draft.length() || suggestion.caret() < 0
                    || suggestion.caret() > suggestion.insertText().length() || !suggestion.insertText().startsWith("\n    "))
                throw new AssertionError("template " + module.name());
            if (module.extension().equals(".es2021.js")) {
                SourceBundle moduleDraft = new SourceBundle(new SourceUnit("main", "main", "// @module\n"), Collections.emptyList(), 9);
                ScriptCompletionApi.Suggestion exported = ScriptCompletionApi.templateResult(
                        new EditorContext(null, moduleDraft, 9, module.id(), "npc", metadata), hook, "").suggestion();
                if (exported == null || !exported.insertText().startsWith("export function interact"))
                    throw new AssertionError("module template lost export");
            }
            ScriptCheckApi.CheckRequest request = new ScriptCheckApi.CheckRequest(
                    new SourceBundle(new SourceUnit("main", "main", module.template("interact", "npc")), Collections.emptyList(), 8),
                    module.id(), "npc", metadata, 8);
            ScriptCheckApi.CheckResult checked = ScriptCheckApi.check(request);
            if (checked.status() != ScriptCheckApi.Status.SUCCESS
                    || checked.findings().stream().anyMatch(f -> f.severity() == ScriptCheckApi.Severity.ERROR))
                throw new AssertionError("check " + module.name() + checked.status());
            ScriptCheckApi.CheckResult asynchronous = ScriptCheckApi.checkAsync(request).get(20, java.util.concurrent.TimeUnit.SECONDS);
            if (asynchronous.status() != ScriptCheckApi.Status.SUCCESS || asynchronous.requestRevision() != 8)
                throw new AssertionError("async check " + module.name());
            System.out.println("HOST_EDITOR_CHECK_PASS " + module.id());
        }
        javax.script.ScriptEngine nashorn = new javax.script.ScriptEngineManager().getEngineByName("nashorn");
        ((javax.script.Compilable) nashorn).compile(new String(java.nio.file.Files.readAllBytes(
                java.nio.file.Paths.get("src/verification/server-smoke.js")), java.nio.charset.StandardCharsets.UTF_8));
        System.out.println("SMOKE_DRIVER_SYNTAX_PASS (not executed)");
        System.out.println("ENGINEPLUS_HOST_CONTRACT_PASS");
    }
}
