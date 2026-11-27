package top.cnpcscripting.python;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

/** Real CPython <-> public Java members, without starting Minecraft or a world. */
public final class PythonRegression {
    private static PythonProcess worker;
    private static HostBridge bridge;
    private static long deadline;
    private static int callbacks;

    public static void main(String[] args) throws Exception {
        bridge = new HostBridge((id, method, values, returnType) -> {
            callbacks++;
            JsonObject request = new JsonObject();
            request.addProperty("kind", "callback");
            request.addProperty("id", id);
            request.addProperty("method", method);
            JsonArray arguments = new JsonArray();
            if (values != null) for (Object value : values) arguments.add(bridge.encode(value));
            request.add("args", arguments);
            worker.send(request);
            JsonObject result = response("callback_result");
            check(!result.has("error"), "callback: " + result);
            return returnType == void.class ? null : bridge.convertResult(result.get("value"), returnType);
        });
        try (PythonProcess process = new PythonProcess("/python/cnpc_worker.py")) {
            worker = process;
            deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            check(response("ready").get("version").getAsString().startsWith("3.15."), "CPython version");
            String source = """
                    from java.lang import System, Math, StringBuilder, Runnable, Thread
                    from java.util import ArrayList, Collections, UUID
                    from java.lang.reflect import Array
                    from java.lang import Integer
                    from java.util.function import IntUnaryOperator
                    from top.cnpcscripting.python import PythonRegression
                    import java.util as util
                    remembered_type = ArrayList
                    callbacks_later = 0
                    def later():
                        global callbacks_later
                        callbacks_later += 1
                        assert System.currentTimeMillis() > 0
                    def init(event):
                        assert System.currentTimeMillis() > 0
                        assert Math.max(3, 9) == 9
                        assert Math.max(3.25, 3.5) == 3.5
                        assert StringBuilder().append('中😀').append(42).toString() == '中😀42'
                        values = ArrayList()
                        values.add('z'); values.add('a')
                        assert values.getClass().getName() == 'java.util.ArrayList'
                        Collections.sort(values, lambda a, b: -1 if a < b else 1)
                        assert values.get(0) == 'a' and values.size() == 2
                        assert util.ArrayList().isEmpty()
                        assert UUID.fromString('00000000-0000-0000-0000-000000000001').toString().endswith('1')
                        op = IntUnaryOperator(lambda value: Math.max(value * 2, 10))
                        assert op.applyAsInt(6) == 12
                        result = []
                        Runnable(lambda: result.append('callback')).run()
                        assert result == ['callback']
                        array = Array.newInstance(Integer.TYPE, 3)
                        array[1] = 42
                        assert len(array) == 3 and array[1] == 42 and array.length == 3
                        PythonRegression.mutableValue = 123
                        assert PythonRegression.mutableValue == 123
                        assert PythonRegression.sumVarargs(1, 2, 3) == 6
                        assert PythonRegression.echoLong(9223372036854775806) == 9223372036854775806
                        box = PythonRegression.Box()
                        box.value = 7
                        assert box.value == 7
                        thread = Thread.State.RUNNABLE
                        assert thread.name() == 'RUNNABLE'
                        assert PythonRegression.echoState('RUNNABLE').name() == 'RUNNABLE'
                        Runnable({'run': lambda: result.append('dictionary')}).run()
                        assert result[-1] == 'dictionary'
                        PythonRegression.remember(later)
                    def tick(event):
                        assert remembered_type().isEmpty()
                        assert System.currentTimeMillis() > 0
                        assert callbacks_later == 1
                    """;
            run("init", source);
            bridge.clear();
            savedCallback.run();
            bridge.clear();
            run("tick", null);
            check(callbacks >= 3, "callbacks actually ran");
        }
        try (PythonProcess checker = new PythonProcess("/python/cnpc_check.py")) {
            JsonObject request = new JsonObject();
            request.addProperty("text", """
                    from java.lang import System
                    from java.util import ArrayList
                    def init(event):
                        values = ArrayList()
                        values.add('ok')
                        System.currentTimeMillis()
                        event.npc.getWorld().getAllPlayers().append(None)
                        event.npc.getName().upper()
                        values.noSuchMethod()
                        event.npc.noSuchNpcMethod()
                        Text.noSuchTextMethod()
                        log('allowed')
                        dump(event)
                    """);
            JsonObject roots = new JsonObject();
            roots.addProperty("Text", "J:top.cnpcplus.script.tools.ScriptText");
            request.add("roots", roots);
            JsonArray events = new JsonArray();
            events.add("noppes.npcs.api.event.NpcEvent$InitEvent");
            request.add("events", events);
            checker.send(request);
            JsonObject result;
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (true) {
                result = checker.receive(until);
                if (result.get("kind").getAsString().equals("result")) break;
                checker.send(PythonStaticCheck.describe(result.get("name").getAsString()));
            }
            var findings = result.getAsJsonArray("findings");
            long errors = java.util.stream.StreamSupport.stream(findings.spliterator(), false)
                    .filter(item -> item.getAsJsonObject().get("severity").getAsString().equals("ERROR")).count();
            check(errors == 3, "three exact API findings, no false globals/imports: " + result);
        }
        Files.writeString(Path.of("Temp/port-1.21.1-20261126/java-python-regression.txt"),
                "PASS: real CPython 3.15 / Python imports of Java / static and instance members / constructors / aliases / nested classes / overloads / varargs / long precision / static and instance fields / arrays / enums / public reflection / reentrant and deferred callbacks / callback method dictionaries / imports across events / static CNPC and CNPCplus API metadata\n", StandardCharsets.UTF_8);
        System.out.println("PYTHON_JAVA_REGRESSION_PASS");
    }

    public static int mutableValue;
    public static final class Box { public int value; }
    private static Runnable savedCallback;
    public static void remember(Runnable callback) { savedCallback = callback; }
    public static Thread.State echoState(Thread.State state) { return state; }
    public static int sumVarargs(int... values) { return java.util.Arrays.stream(values).sum(); }
    public static long echoLong(long value) { return value; }

    private static void run(String function, String code) throws Exception {
        JsonObject request = new JsonObject();
        request.addProperty("kind", "run");
        request.addProperty("function", function);
        if (code != null) request.addProperty("code", code);
        request.add("globals", new JsonObject());
        request.add("event", new JsonObject());
        worker.send(request);
        JsonObject result = response("result");
        check(!result.has("error"), "Python " + function + ": " + result);
    }

    private static JsonObject response(String expected) throws Exception {
        while (true) {
            JsonObject message = worker.receive(deadline);
            String kind = message.get("kind").getAsString();
            if (kind.equals(expected)) return message;
            check(kind.equals("rpc"), "unexpected message: " + message);
            JsonObject reply = new JsonObject();
            try { reply.add("value", bridge.dispatch(message)); }
            catch (ReflectiveOperationException | RuntimeException failure) { reply.addProperty("error", failure.toString()); }
            worker.send(reply);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
