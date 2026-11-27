package top.cnpcscripting.verification;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.neoforged.neoforge.common.util.FakePlayerFactory;
import noppes.npcs.api.entity.ICustomNpc;
import noppes.npcs.api.event.NpcEvent;
import noppes.npcs.controllers.ScriptContainer;
import noppes.npcs.entity.EntityNPCInterface;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcplus.api.script.ScriptPageApi;

/** Runs the delivered source verbatim; records and forwards real NPC say calls. */
public final class SayDocumentationVerification {
    private static final Path ROOT = Path.of(System.getProperty("cnpcscripting.root"));
    private static final Path REPORT = Path.of("say-documentation-verification.txt");
    private static final List<String> results = new ArrayList<>();
    private static final List<String> messages = new ArrayList<>();
    private static ICustomNpc speakingNpc;
    private static ScriptContainer delayed;

    public static void run(ICustomNpc npc, ScriptContainer script) throws Exception {
        speakingNpc = (ICustomNpc) Proxy.newProxyInstance(ICustomNpc.class.getClassLoader(),
                new Class<?>[]{ICustomNpc.class}, (proxy, method, args) -> {
                    if (method.getName().equals("say")) messages.add(String.valueOf(args[0]));
                    try {
                        return method.invoke(npc, args);
                    } catch (InvocationTargetException exception) {
                        throw exception.getCause();
                    }
                });
        var player = FakePlayerFactory.getMinecraft((ServerLevel) npc.getMCEntity().level());
        Map<String, String> languages = Map.of("01", PortVerification.javascript(), "02", "Python 3.15",
                "03", "Java", "04", "Groovy 4.x", "05", "Zergatul", "06", "Lua 5.2 (LuaJ)",
                "07", "ES2024 (GraalJS)");
        Set<String> globals = new HashSet<>(ScriptContainer.Data.keySet());
        globals.addAll(Set.of("log", "dump", "print", "println", "event"));
        try (var files = Files.list(ROOT.resolve("AI脚本文档"))) {
            for (Path file : files.sorted().toList()) {
                String language = languages.get(file.getFileName().toString().substring(0, 2));
                if (language == null) continue;
                String text = Files.readString(file);
                String source = text.split("<<<完整NPC示例>>>", -1)[1].split("<<<示例结束>>>", -1)[0].strip();
                var analysis = ScriptCheckApi.analyzeDetailed(new ScriptCheckApi.Source(source, language, globals),
                        true, Set.of("interact", "damaged"));
                check(analysis.state() == ScriptCheckApi.AnalysisState.COMPLETE
                        && analysis.findings().stream().noneMatch(item -> item.severity() == ScriptCheckApi.Severity.ERROR),
                        "documentation self-check " + file.getFileName() + ": " + analysis);
                load(script, language, source);
                script.run("interact", new NpcEvent.InteractEvent(speakingNpc, player));
                script.run("interact", new NpcEvent.InteractEvent(speakingNpc, player));
                check(!script.errored && messages.stream().anyMatch(item -> item.contains("次数=1"))
                        && messages.stream().anyMatch(item -> item.contains("次数=2")),
                        "documentation live state/say " + language + ": " + script.console + " " + messages);
                var damage = damage();
                script.run("damaged", damage);
                check(!script.errored && damage.damage == 5F && messages.stream().anyMatch(item -> item.contains("伤害=")),
                        "documentation live damage/say " + language + ": " + script.console + " " + messages);
            }
        }
        Map<String, String> folders = Map.of("JavaScript", PortVerification.javascript(), "Python", "Python 3.15",
                "Java", "Java", "Groovy", "Groovy 4.x", "Zergatul", "Zergatul", "Lua", "Lua 5.2 (LuaJ)",
                "ES2024", "ES2024 (GraalJS)");
        try (var files = Files.walk(ROOT.resolve("测试脚本/正常脚本"))) {
            for (Path file : files.filter(Files::isRegularFile).sorted().toList()) {
                String name = file.getFileName().toString();
                boolean time = name.startsWith("01_"), damageTest = name.startsWith("04_");
                boolean modern = file.getParent().endsWith("ES2024") && (name.startsWith("06_") || name.startsWith("07_"));
                if (!time && !damageTest && !modern) continue;
                load(script, folders.get(file.getParent().getFileName().toString()), Files.readString(file));
                if (damageTest) {
                    var damage = damage();
                    script.run("damaged", damage);
                    check(damage.damage == 5F && messages.size() == 1, "normal damage writes once " + file.getFileName());
                } else {
                    script.run("interact", new NpcEvent.InteractEvent(speakingNpc, player));
                    if (time) check(messages.stream().anyMatch(item -> item.contains("Java time=") || item.contains("Java 时间=")), "normal time say " + file.getFileName());
                    if (name.startsWith("06_")) check(messages.contains("async=6")
                            && messages.stream().anyMatch(item -> item.contains("sum=6 power=8 big=1001 fallback=OK")), "ES2024 async say " + messages);
                    if (name.startsWith("07_")) check(messages.contains("promise=OK")
                            && messages.stream().anyMatch(item -> item.contains("groups=2/2 regexp=true wellformed=true buffer=24 last=3 sorted=1,2,3")), "ES2024 builtins say " + messages);
                }
                check(!script.errored && !messages.isEmpty(), "normal runtime say " + file.getFileName() + ": " + script.console);
            }
        }
        for (var example : Map.of("py", "Python 3.15", "java", "Java", "groovy", "Groovy 4.x").entrySet()) {
            load(script, example.getValue(), Files.readString(ROOT.resolve("examples/npc_faction." + example.getKey())));
            script.run("init", new NpcEvent.InitEvent(speakingNpc));
            script.run("interact", new NpcEvent.InteractEvent(speakingNpc, player));
            check(!script.errored && messages.size() == 2, "example faction say " + example.getKey() + ": " + script.console);
            load(script, example.getValue(), Files.readString(ROOT.resolve("examples/npc_dps_limit." + example.getKey())));
            var damage = damage();
            script.run("damaged", damage);
            check(!script.errored && damage.damage == 5F && messages.size() == 1, "example damage say " + example.getKey() + ": " + script.console);
        }
    }

    public static void startDelayed(ICustomNpc npc) throws Exception {
        var player = FakePlayerFactory.getMinecraft((ServerLevel) npc.getMCEntity().level());
        var handler = ((EntityNPCInterface) npc.getMCEntity()).script;
        delayed = new ScriptContainer(handler);
        handler.getScripts().add(delayed);
        // The live NPC also dispatches tick automatically; isolate this fixture's dispatch
        // so the unchanged tick body receives our forwarding say observer exactly once.
        load(delayed, "Python 3.15", Files.readString(ROOT.resolve("测试脚本/正常脚本/Python/03_CNPCplus查询与延迟回调.py"))
                + "\nverification_tick = tick\ndel tick\n");
        delayed.run("interact", new NpcEvent.InteractEvent(speakingNpc, player));
        check(!delayed.errored && messages.stream().anyMatch(item -> item.contains("已安排 20 tick 回调")), "Python delayed example scheduled: " + delayed.console);
    }

    public static void tick() throws Exception {
        delayed.run("verification_tick", new NpcEvent.UpdateEvent(speakingNpc));
        if (delayed.errored) check(false, "Python delayed new-event poll: " + delayed.console);
    }

    public static boolean delayedFinished() {
        return messages.contains("Python 03 延迟回调完成");
    }

    public static void finish() throws Exception {
        check(messages.stream().filter("Python 03 延迟回调完成"::equals).count() == 1,
                "Python delayed completion consumed once through a fresh tick event");
        Files.writeString(REPORT, "PASS\n" + String.join("\n", results));
    }

    private static NpcEvent.DamagedEvent damage() {
        var level = (ServerLevel) speakingNpc.getMCEntity().level();
        return new NpcEvent.DamagedEvent(speakingNpc, null, 20, level.damageSources().generic());
    }

    private static void load(ScriptContainer script, String language, String source) {
        messages.clear();
        script.load(new CompoundTag());
        ScriptPageApi.setLanguageOverride(script, language);
        script.script = source;
    }

    private static void check(boolean condition, String message) throws Exception {
        results.add((condition ? "PASS " : "FAIL ") + message);
        Files.writeString(REPORT, String.join("\n", results));
        if (!condition) throw new AssertionError(message);
    }
}
