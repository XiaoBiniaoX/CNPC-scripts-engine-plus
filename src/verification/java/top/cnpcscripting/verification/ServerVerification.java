package top.cnpcscripting.verification;

import com.mojang.logging.LogUtils;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import noppes.npcs.CustomNpcs;
import noppes.npcs.api.entity.ICustomNpc;
import noppes.npcs.api.event.NpcEvent;
import noppes.npcs.api.wrapper.WrapperNpcAPI;
import noppes.npcs.controllers.ScriptContainer;
import noppes.npcs.controllers.ScriptController;
import noppes.npcs.entity.EntityNPCInterface;
import top.cnpcplus.persist.NpcScriptExternalStore;
import top.cnpcscripting.CnpcScripting;
import top.cnpcscripting.python.PythonExecutor;
import top.cnpcscripting.engine.Languages;
import top.cnpcscripting.engine.JvmExecutor;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Included only by -Pverify; never packaged in the release JAR. */
@EventBusSubscriber(modid = CnpcScripting.MOD_ID)
public final class ServerVerification {
    private static MinecraftServer server;
    private static ICustomNpc npc;
    private static ScriptContainer script;
    private static int phase;
    private static int ticks;
    private static Path report;

    @SubscribeEvent
    public static void start(ServerStartedEvent event) {
        if (!Boolean.getBoolean("cnpcscripting.verify") || !event.getServer().isDedicatedServer()) return;
        server = event.getServer();
        report = Path.of("verification-result.txt");
        try {
            check(ScriptController.Instance.languages.get(CnpcScripting.LANGUAGE).equals(".py"), "language registration");
            check(CustomNpcs.Server == server && server.isSameThread(), "server thread");
            npc = WrapperNpcAPI.Instance().createNPC(server.overworld());
            npc.setName("Python315Verification");
            EntityNPCInterface entity = (EntityNPCInterface) npc.getMCEntity();
            var spawn = server.overworld().getSharedSpawnPos();
            entity.moveTo(spawn.getX() + 0.5, spawn.getY() + 2, spawn.getZ() + 0.5, 0, 0);
            entity.setNoAi(true);
            entity.setNoGravity(true);
            check(server.overworld().addFreshEntity(entity), "verification NPC is a live world owner");
            entity.script.setLanguage(CnpcScripting.LANGUAGE);
            entity.script.setEnabled(true);
            script = new ScriptContainer(entity.script);
            entity.script.getScripts().add(script);
            PortVerification.run(npc, script);
            SayDocumentationVerification.run(npc, script);
            entity.script.setLanguage(CnpcScripting.LANGUAGE);
            top.cnpcplus.api.script.ScriptPageApi.setLanguageOverride(script, "");
            reload("");
            script.script = """
                    import sys
                    def init(event):
                        assert sys.version_info[:2] == (3, 15)
                        event.npc.getTempdata().put('python_version', sys.version.split()[0])
                        event.npc.setName('Python桥接成功')
                        event.npc.getTempdata().put('faction', event.npc.getFaction().getId())
                        event.npc.getTempdata().put('large_integer', 9007199254740993)
                        point = CNPCPlusMath.position(1, 2, 3)
                        assert point.x() == 1 and point.y() == 2
                        assert Text.render(Text.compile('{name}'), {'name': '测试'}) == '测试'
                        event.npc.getAi().setWalkingSpeed(4)
                        print('CPython native / Unicode / CNPCplus / API PASS')
                    def damaged(event):
                        event.damage = 3.5
                        event.setCanceled(True)
                    """;
            script.run("init", new NpcEvent.InitEvent(npc));
            check(!script.errored, "initial script: " + script.console);
            check(npc.getName().equals("Python桥接成功"), "live NPC write");
            check(npc.getTempdata().get("large_integer").toString().equals("9007199254740993"), "lossless Java long");
            NpcEvent.DamagedEvent damage = new NpcEvent.DamagedEvent(npc, null, 20, server.overworld().damageSources().generic());
            script.run("damaged", damage);
            check(!script.errored && damage.damage == 3.5F && damage.isCanceled(), "event write/cancel");
            script.run("absent_hook", new NpcEvent.InitEvent(npc));
            check(!script.errored, "missing hook");

            // Existing CNPCplus separation must preserve Python language and source.
            CompoundTag saved = entity.saveWithoutId(new CompoundTag());
            check(saved.contains(NpcScriptExternalStore.ID_KEY), "CNPCplus external script ID");
            EntityNPCInterface restored = (EntityNPCInterface) WrapperNpcAPI.Instance().createNPC(server.overworld()).getMCEntity();
            restored.load(saved);
            check(restored.script.getLanguage().equals(CnpcScripting.LANGUAGE), "separated language round trip");
            check(restored.script.getScripts().get(0).script.equals(script.script), "separated source round trip");

            // Port of the supplied faction script executes against a real NPC wrapper.
            reload(Files.readString(Path.of(System.getProperty("cnpcscripting.root"), "examples/npc_faction.py"), StandardCharsets.UTF_8));
            script.run("interact", new NpcEvent.InitEvent(npc));
            check(!script.errored, "ported faction script: " + script.console);
            reload(Files.readString(Path.of(System.getProperty("cnpcscripting.root"), "examples/npc_dps_limit.py"), StandardCharsets.UTF_8));
            damage = new NpcEvent.DamagedEvent(npc, null, 20, server.overworld().damageSources().generic());
            script.run("damaged", damage);
            check(damage.damage == 5F && !script.errored, "damage example");

            reload(Files.readString(Path.of(System.getProperty("cnpcscripting.root"), "examples/npc_async.py"), StandardCharsets.UTF_8) + """

                    def verify_async_result(event):
                        if _task is not None and _task.done():
                            result = _task.result()
                            assert result['sum'] == sum(i * i for i in range(100000))
                            event.npc.getTempdata().put('async_result', result['sum'])
                    """);
            script.run("interact", new NpcEvent.InitEvent(npc));
            check(!script.errored, "async submission");
            PortVerification.scheduleLifetimeChecks(entity.script);
            SayDocumentationVerification.startDelayed(npc);
            phase = 1;
        } catch (Throwable exception) {
            fail(exception);
        }
    }

    @SubscribeEvent
    public static void tick(ServerTickEvent.Post event) {
        if (server == null || phase == 0) return;
        try {
            check(++ticks < 100, "async completed within 100 server ticks");
            SayDocumentationVerification.tick();
            if (phase == 1) script.run("verify_async_result", new NpcEvent.InitEvent(npc));
            script.run("tick", new NpcEvent.InitEvent(npc));
            check(!script.errored, "async poll: " + script.console);
            if (phase == 1 && npc.getTempdata().get("async_result") != null) {
                check(npc.getTempdata().get("async_result").toString().equals("333328333350000"), "async example result");
                reload("""
                        import cnpc_async
                        task = None
                        def init(event):
                            global task
                            task = cnpc_async.submit(lambda data: event.npc.getName(), {})
                        def tick(event):
                            if task.done():
                                try:
                                    task.result()
                                except RuntimeError as error:
                                    assert 'background threads' in str(error)
                                    event.npc.getTempdata().put('async_guard', True)
                        """);
                script.run("init", new NpcEvent.InitEvent(npc));
                phase = 2;
            } else if (phase == 2 && Boolean.TRUE.equals(npc.getTempdata().get("async_guard"))
                    && SayDocumentationVerification.delayedFinished()) {
                SayDocumentationVerification.finish();
                reload("""
                        saved = None
                        def init(event):
                            global saved
                            saved = event.npc
                        def tick(event):
                            try:
                                saved.getName()
                            except RuntimeError as error:
                                assert 'expired' in str(error)
                                event.npc.getTempdata().put('expiry_guard', True)
                        """);
                script.run("init", new NpcEvent.InitEvent(npc));
                script.run("tick", new NpcEvent.InitEvent(npc));
                check(Boolean.TRUE.equals(npc.getTempdata().get("expiry_guard")), "expired host handles");
                reload("def init(event):\n    raise ValueError('intentional verification error')\n");
                script.run("init", new NpcEvent.InitEvent(npc));
                check(script.errored && script.console.values().toString().contains("intentional verification error"), "Python traceback");

                // A language change must work even after an exception/missing function.
                PortVerification.checkLifetimes();
                EntityNPCInterface entity = (EntityNPCInterface) npc.getMCEntity();
                ScriptContainer.Data.put("VerificationMarker", "present");
                entity.script.setLanguage(PortVerification.javascript());
                script.script = "function init(event) { event.npc.getTempdata().put('switched_js', true); }";
                script.run("init", new NpcEvent.InitEvent(npc));
                check(!script.errored && Boolean.TRUE.equals(npc.getTempdata().get("switched_js")), "switch away from failed Python engine");
                entity.script.setLanguage(CnpcScripting.LANGUAGE);
                reload("def init(event):\n    event.npc.getTempdata().put('reloaded', True)\n");
                script.run("init", new NpcEvent.InitEvent(npc));
                check(Boolean.TRUE.equals(npc.getTempdata().get("reloaded")), "switch back/reload");

                CnpcScripting.TIMEOUT_MS.set(200);
                reload("def init(event):\n    while True:\n        pass\n");
                long before = System.nanoTime();
                script.run("init", new NpcEvent.InitEvent(npc));
                check(script.errored && script.console.values().toString().contains("timed out"), "timeout terminates interpreter");
                check(System.nanoTime() - before < 5_000_000_000L, "bounded timeout");
                CnpcScripting.TIMEOUT_MS.set(2000);
                Files.writeString(report, "PASS: CPython 3.15 / real CNPC event/API / Unicode / CNPCplus tools / long precision / event cancellation / missing hooks / CNPCplus NBT separation round trip / examples / async data / worker API guard / handle expiry / traceback / language switch / reload / timeout / shutdown\n");
                LogUtils.getLogger().info("CNPC_PYTHON_SERVER_VERIFICATION_PASS");
                phase = 0;
                server.halt(false);
            }
        } catch (Throwable exception) {
            fail(exception);
        }
    }

    private static void reload(String code) {
        script.load(new CompoundTag());
        script.script = code;
    }

    @SubscribeEvent
    public static void stopped(net.neoforged.neoforge.event.server.ServerStoppedEvent event) throws Exception {
        if (server == null || !event.getServer().isDedicatedServer()) return;
        for (Class<?> type : new Class<?>[]{PythonExecutor.class, JvmExecutor.class}) {
            var live = type.getDeclaredField("LIVE");
            live.setAccessible(true);
            check(((java.util.Set<?>) live.get(null)).isEmpty(), "host shutdown releases " + type.getSimpleName());
        }
        Files.writeString(Path.of("host-shutdown.txt"), "PASS: CNPCplus owns and closes registered executors; no addon stop listener\n");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void fail(Throwable exception) {
        LogUtils.getLogger().error("CNPC_PYTHON_SERVER_VERIFICATION_FAIL", exception);
        try { Files.writeString(report, "FAIL: " + exception + "\n" + (script == null ? "" : script.console)); }
        catch (java.io.IOException writeFailure) { exception.addSuppressed(writeFailure); }
        phase = 0;
        PythonExecutor.closeAll();
        server.halt(false);
    }

}
