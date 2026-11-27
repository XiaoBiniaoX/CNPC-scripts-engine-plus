package top.cnpcscripting.verification;

import java.nio.file.*;
import java.util.*;
import net.minecraft.nbt.CompoundTag;
import noppes.npcs.api.entity.ICustomNpc;
import noppes.npcs.api.event.NpcEvent;
import noppes.npcs.controllers.ScriptContainer;
import noppes.npcs.controllers.ScriptController;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcplus.api.script.ScriptCompletionApi;
import top.cnpcplus.api.script.ScriptPageApi;
import top.cnpcplus.api.script.ScriptLanguageApi;
import top.cnpcplus.api.script.ScriptEditorApi;
import top.cnpcplus.api.script.ScriptMetadataApi;
import top.cnpcplus.api.script.ScriptDiagnosticApi;
import top.cnpcplus.api.script.ScriptScopeApi;
import top.cnpcplus.api.script.ApiText;
import top.cnpcscripting.engine.Languages;
import top.cnpcplus.script.tools.ScriptScope;
import top.cnpcplus.script.tools.ScriptScheduler;
import noppes.npcs.controllers.IScriptHandler;

/** Uses the actual transformed CNPC host and real language runtimes, never shipped. */
public final class PortVerification {
    private static final List<String> results = new ArrayList<>();
    private static final Path report = Path.of("port-verification.txt");
    private static final Set<String> HOOKS = Set.of("init", "interact", "damaged", "tick", "tickfix", "timer");
    private static boolean callbackRan, cancelledCallbackRan;
    private static ScriptScheduler.TaskHandle stableTask, cancelledTask;

    public static String javascript() {
        return ScriptController.Instance.languages.keySet().stream()
                .filter(name -> Languages.find(name) == null && name.equalsIgnoreCase("ECMAScript"))
                .findFirst().orElseThrow(() -> new AssertionError("Original ECMAScript engine missing: " + ScriptController.Instance.languages));
    }

    public static void run(ICustomNpc npc, ScriptContainer script) throws Exception {
        String js = javascript();
        check(!ScriptController.Instance.factories.get(js.toLowerCase(Locale.ROOT)).getClass().getName()
                .contains("cnpcscripting"), "original JS factory retained");
        Map<String, String> snippets = new LinkedHashMap<>();
        snippets.put(js, "function init(e) { e.npc.getTempdata().put('port', 'JS'); }");
        snippets.put("Python 3.15", "def init(e):\n    e.npc.getTempdata().put('port', 'Python 3.15')\n");
        snippets.put("Java", "public void init(noppes.npcs.api.event.NpcEvent.InitEvent e) { e.npc.getTempdata().put(\"port\", \"Java\"); }");
        snippets.put("Groovy 4.x", "def init(e) { e.npc.getTempdata().put('port', 'Groovy 4.x') }");
        snippets.put("Zergatul", "void init(Java<noppes.npcs.api.event.NpcEvent$InitEvent> e) { e.npc.getTempdata().put(\"port\", \"Zergatul\"); }");
        snippets.put("Lua 5.2 (LuaJ)", "function init(e) e.npc:getTempdata():put('port', 'Lua 5.2 (LuaJ)') end");
        snippets.put("ES2024 (GraalJS)", "const marker = {value: 'ES2024 (GraalJS)'}; function init(e) { e.npc.getTempdata().put('port', marker?.value); }");
        check(ScriptLanguageApi.languages().size() == 6, "six official runtime registrations");
        CompoundTag legacy = new CompoundTag();
        legacy.putString("CNPCScriptingLanguage", "Java");
        script.load(legacy);
        check(ScriptPageApi.getLanguageOverride(script).equals("cnpcscripting:java"), "legacy language migrates to canonical id");
        check(!legacy.contains("CNPCPlusLanguage"), "migration leaves input NBT unchanged");
        var migrated = script.save(legacy.copy());
        check(migrated.getString("CNPCPlusLanguage").equals("cnpcscripting:java")
                && !migrated.contains("CNPCScriptingLanguage"), "save contains only official language key");
        legacy.putString("CNPCPlusLanguage", "");
        script.load(legacy);
        check(ScriptPageApi.getLanguageOverride(script).isEmpty(), "explicit official inheritance wins over legacy language");
        legacy.putString("CNPCPlusLanguage", "thirdparty:unavailable");
        script.load(legacy);
        check(ScriptPageApi.getEffectiveLanguage(script).equals("thirdparty:unavailable"), "unknown language is preserved");
        for (var entry : snippets.entrySet()) {
            String language = entry.getKey();
            script.load(new CompoundTag());
            ScriptPageApi.setLanguageOverride(script, language);
            script.script = entry.getValue();
            script.run("missing_verification_hook", new NpcEvent.InitEvent(npc));
            script.run("init", new NpcEvent.InitEvent(npc));
            check(!script.errored, language + " executes: " + script.console);
            check((language.equals(js) ? "JS" : language).equals(npc.getTempdata().get("port")), language + " writes live API");
            CompoundTag saved = script.save(new CompoundTag());
            script.load(saved);
            check(ScriptLanguageApi.resolve(language).equals(ScriptPageApi.getEffectiveLanguage(script)) && entry.getValue().equals(script.script), language + " page NBT round trip");
            script.run("init", new NpcEvent.InitEvent(npc));
            check(!script.errored, language + " reload");
        }
        // Java 21 syntax and class files must work through the embedded compiler.
        ScriptPageApi.setLanguageOverride(script, "Java");
        script.script = "public void init(noppes.npcs.api.event.NpcEvent.InitEvent e) { Object x = \"J21\"; String value = switch(x) { case String s -> s; default -> \"bad\"; }; e.npc.getTempdata().put(\"port\", value); }";
        script.run("init", new NpcEvent.InitEvent(npc));
        check(!script.errored && "J21".equals(npc.getTempdata().get("port")), "Java 21 pattern switch");

        Map<String, String> names = Map.of("Python", "Python 3.15", "Java", "Java", "Groovy", "Groovy 4.x",
                "Zergatul", "Zergatul", "Lua", "Lua 5.2 (LuaJ)", "ES2024", "ES2024 (GraalJS)", "JavaScript", js);
        Path root = Path.of(System.getProperty("cnpcscripting.root"));
        Set<String> globals = new HashSet<>(ScriptContainer.Data.keySet());
        globals.addAll(Set.of("log", "dump", "print", "println", "event"));
        int normal = 0, broken = 0;
        try (var paths = Files.walk(root.resolve("测试脚本"))) {
            for (Path file : paths.filter(Files::isRegularFile).sorted().toList()) {
                String folder = file.getParent().getFileName().toString();
                if (!names.containsKey(folder) || file.toString().endsWith(".mjs")) continue;
                String language = names.get(folder), text = Files.readString(file);
                var analysis = ScriptCheckApi.analyzeDetailed(new ScriptCheckApi.Source(text, language, globals), true, HOOKS);
                check(analysis.state() == ScriptCheckApi.AnalysisState.COMPLETE, "declared checker completed " + file.getFileName() + ": " + analysis);
                var findings = analysis.findings();
                check(findings.stream().noneMatch(item -> item.translationKey().contains("failed")), "checker backend " + file.getFileName() + ": " + findings);
                long errors = findings.stream().filter(item -> item.severity() == ScriptCheckApi.Severity.ERROR).count();
                boolean damaged = file.toString().contains("损坏脚本");
                if (!damaged) {
                    normal++;
                    check(errors == 0, "normal self-check " + folder + "/" + file.getFileName() + ": " + findings);
                } else {
                    broken++;
                    boolean detectable = file.getFileName().toString().startsWith("01_") || Set.of("Java", "Zergatul", "Python").contains(folder);
                    if (detectable) check(errors > 0, "damaged self-check " + folder + "/" + file.getFileName() + ": " + findings);
                    else results.add("INFO dynamic API/arity runtime-only: " + file.getFileName() + " findings=" + findings);
                }
                Files.writeString(report, String.join("\n", results));
            }
        }
        check(normal == 42 && broken == 21, "42 normal and 21 damaged main scripts checked");
        String python = System.getProperty("cnpcscripting.python");
        try {
            System.setProperty("cnpcscripting.python", root.resolve("Temp/port-1.21.1-20261126/missing-python.exe").toString());
            var incomplete = ScriptCheckApi.analyzeDetailed(new ScriptCheckApi.Source("pass\n", "cnpcscripting:py", Set.of()), true, HOOKS);
            check(incomplete.state() == ScriptCheckApi.AnalysisState.INCOMPLETE
                    && incomplete.findings().stream().anyMatch(item -> item.translationKey().equals("cnpcscripting.check.failed")),
                    "missing Python backend reports INCOMPLETE instead of success");
        } finally {
            if (python == null) System.clearProperty("cnpcscripting.python");
            else System.setProperty("cnpcscripting.python", python);
        }
        for (String language : names.values()) {
            if (language.equals(js)) continue;
            var descriptor = ScriptLanguageApi.find(language).orElseThrow();
            check(Languages.find(descriptor.id()) != null && ScriptLanguageApi.extension(descriptor.id()).equals(Languages.find(language).extension()), language + " canonical lookup/extension");
            var metadata = ScriptMetadataApi.hooks("cnpcplus:npc", List.of("interact"));
            String template = ScriptEditorApi.hookTemplate(descriptor.id(), metadata.getFirst());
            check(template.contains("interact(") && !template.contains("\r"), language + " official template");
            check(ScriptEditorApi.highlight(new ScriptEditorApi.EditorSource(template, descriptor.id(), "cnpcplus:npc", metadata))
                    .filter(spans -> !spans.isEmpty()).isPresent(), language + " server-safe text highlighting");
            check(ScriptEditorApi.completionHelp(descriptor.id()).translatable(), language + " deferred help translation");
            String text = "CNPCPlusMath.cla";
            var completion = ScriptCompletionApi.complete(new ScriptCompletionApi.Request(
                    text, text.length(), language, "NpcEvent", List.of("interact"), true));
            check(completion.error().isEmpty() && completion.suggestions().stream()
                    .anyMatch(item -> item.insertText().equals(language.equals("Lua 5.2 (LuaJ)") ? ":clamp()" : "clamp()")),
                    language + " API completion: " + completion);
            var hook = ScriptCompletionApi.complete(new ScriptCompletionApi.Request(
                    "inter", 5, language, "NpcEvent", List.of("interact"), true));
            check(hook.error().isEmpty() && hook.suggestions().stream()
                    .anyMatch(item -> item.insertText().contains("interact(")), language + " hook completion template");
        }
        Map<String, String> failures = Map.of(
                "Python 3.15", "# diagnostic\ndef init(e):\n    raise ValueError('diagnostic')\n",
                "Java", "// diagnostic\npublic void init( {\n",
                "Groovy 4.x", "// diagnostic\ndef init( {\n",
                "Zergatul", "// diagnostic\nvoid init( {\n",
                "Lua 5.2 (LuaJ)", "-- diagnostic\nfunction init( end\n",
                "ES2024 (GraalJS)", "// diagnostic\nfunction init( {\n");
        for (var entry : failures.entrySet()) {
            script.load(new CompoundTag());
            ScriptPageApi.setLanguageOverride(script, entry.getKey());
            script.script = entry.getValue();
            script.run("init", new NpcEvent.InitEvent(npc));
            var diagnostic = ScriptDiagnosticApi.getRuntimeError(script).orElseThrow();
            check(script.errored && diagnostic.sourceId().equals("main") && diagnostic.offset() > 0,
                    entry.getKey() + " located runtime error: " + script.console);
            CompoundTag saved = script.save(new CompoundTag());
            script.load(saved);
            check(diagnostic.equals(ScriptDiagnosticApi.getRuntimeError(script).orElseThrow()),
                    entry.getKey() + " error NBT round trip");
        }
        Map<String, String> runtimeFailures = Map.of(
                "Python 3.15", "# diagnostic\ndef init(e):\n    raise ValueError('diagnostic')\n",
                "Java", "import java.lang.Integer;\npublic void init(noppes.npcs.api.event.NpcEvent.InitEvent e) {\n    Integer.parseInt(\"diagnostic\");\n}\n",
                "Groovy 4.x", "// diagnostic\ndef init(e) {\n    throw new IllegalStateException('diagnostic')\n}\n",
                "Zergatul", "// diagnostic\nvoid init(Java<noppes.npcs.api.event.NpcEvent$InitEvent> e) {\n    Java<java.lang.Integer>.parseInt(\"diagnostic\");\n}\n",
                "Lua 5.2 (LuaJ)", "-- diagnostic\nfunction init(e)\n    error('diagnostic')\nend\n",
                "ES2024 (GraalJS)", "// diagnostic\nfunction init(e) {\n    throw new Error('diagnostic');\n}\n");
        for (var entry : runtimeFailures.entrySet()) {
            script.load(new CompoundTag());
            ScriptPageApi.setLanguageOverride(script, entry.getKey());
            script.script = entry.getValue();
            script.run("init", new NpcEvent.InitEvent(npc));
            var diagnostic = ScriptDiagnosticApi.getRuntimeError(script).orElseThrow();
            int thirdLine = script.script.indexOf('\n', script.script.indexOf('\n') + 1) + 1;
            check(script.errored && diagnostic.sourceId().equals("main") && diagnostic.offset() == thirdLine,
                    entry.getKey() + " hook exception line 3: " + script.console);
            script.script += "\n";
            check(ScriptDiagnosticApi.getRuntimeError(script).isEmpty(), entry.getKey() + " changed source invalidates old diagnostic");
        }
        var snapshot = ScriptPageApi.snapshot(script);
        var diagnostic = new ScriptDiagnosticApi.RuntimeDiagnostic("main", 0, 1, ApiText.literal("mapped"));
        check(ScriptDiagnosticApi.reportRuntimeError(script, snapshot, diagnostic), "current snapshot accepts diagnostic");
        ScriptContainer other = new ScriptContainer(((noppes.npcs.entity.EntityNPCInterface) npc.getMCEntity()).script);
        check(!ScriptDiagnosticApi.reportRuntimeError(other, snapshot, diagnostic), "cross-page diagnostic rejected");
        ScriptDiagnosticApi.clearRuntimeError(script);
        check(ScriptDiagnosticApi.getRuntimeError(script).isEmpty() && script.errored == false,
                "diagnostic clear does not create an execution error");
        script.script += "\n";
        check(!ScriptDiagnosticApi.reportRuntimeError(script, snapshot, diagnostic), "stale diagnostic rejected");
        check(ScriptScopeApi.currentContext().isEmpty() && ScriptScopeApi.captureLifetime().isEmpty(), "scope does not leak outside execution");
        Files.writeString(report, "PASS\n" + String.join("\n", results));
    }

    public static void scheduleLifetimeChecks(IScriptHandler handler) {
        ScriptContainer stable = new ScriptContainer(handler), changed = new ScriptContainer(handler);
        handler.getScripts().add(stable);
        handler.getScripts().add(changed);
        ScriptPageApi.setLanguageOverride(stable, "Java");
        ScriptPageApi.setLanguageOverride(changed, "Java");
        ScriptScheduler scheduler = new ScriptScheduler();
        ScriptScope.run(stable, handler, new Object(), () -> {
            stableTask = scheduler.runLater(1, () -> callbackRan = true);
            return "";
        });
        ScriptScope.run(changed, handler, new Object(), () -> {
            cancelledTask = scheduler.runLater(1, () -> cancelledCallbackRan = true);
            return "";
        });
        ScriptPageApi.setLanguageOverride(changed, "Lua 5.2 (LuaJ)");
    }

    public static void checkLifetimes() throws Exception {
        check(callbackRan && "COMPLETED".equals(stableTask.getState()), "unchanged page callback executes");
        check(!cancelledCallbackRan && cancelledTask.isCancelled(), "changed page callback cancels");
        Files.writeString(report, "PASS\n" + String.join("\n", results));
    }

    private static void check(boolean condition, String message) throws java.io.IOException {
        results.add((condition ? "PASS " : "FAIL ") + message);
        Files.writeString(report, String.join("\n", results));
        if (!condition) throw new AssertionError(message);
    }
}
