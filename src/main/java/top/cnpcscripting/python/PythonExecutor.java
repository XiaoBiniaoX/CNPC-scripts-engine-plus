package top.cnpcscripting.python;

import bin.cnpcplus.api.script.InvocationContext;
import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptHostApi;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.SourceBundle;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import noppes.npcs.CustomNpcs;
import top.cnpcscripting.CnpcScripting;
import top.cnpcscripting.engine.RuntimeSource;
import java.io.IOException;
import java.lang.ref.PhantomReference;
import java.lang.ref.ReferenceQueue;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** The host owns the generation. This adapter owns only the external interpreter and its RPC deadline. */
public final class PythonExecutor implements ScriptRuntime {
    private static final ReferenceQueue<PythonExecutor> COLLECTED = new ReferenceQueue<>();
    private static final Set<Cleanup> CHILDREN = java.util.concurrent.ConcurrentHashMap.newKeySet();
    static {
        Thread reaper = new Thread(() -> {
            try { while (true) ((Cleanup) COLLECTED.remove()).clean(); }
            catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }, "CNPC Python cleanup");
        reaper.setDaemon(true);
        reaper.start();
    }
    private static final class Cleanup extends PhantomReference<PythonExecutor> {
        private final Process child;
        Cleanup(PythonExecutor owner, Process child) { super(owner, COLLECTED); this.child = child; CHILDREN.add(this); }
        void clean() { if (CHILDREN.remove(this)) child.destroyForcibly(); clear(); }
    }

    private final PageContext page;
    private final HostBridge bridge = new HostBridge(this::callback);
    private PythonProcess process;
    private Cleanup cleanup;
    private RuntimeSource source;
    private int depth;
    private long deadline;

    public PythonExecutor(PageContext page) { this.page = page; }

    @Override public void load(SourceBundle bundle, Map<String, Object> globals) throws Exception {
        source = new RuntimeSource(bundle);
        process = new PythonProcess("/python/cnpc_worker.py");
        cleanup = new Cleanup(this, process.process);
        page.scope().manage(cleanup::clean);
        JsonObject ready = process.receive(System.nanoTime() + TimeUnit.SECONDS.toNanos(10));
        if (!ready.get("kind").getAsString().equals("ready") || !ready.get("version").getAsString().startsWith("3.15."))
            throw new IOException("Expected CPython 3.15, received " + ready);
        JsonObject request = new JsonObject();
        request.addProperty("kind", "load");
        request.addProperty("code", source.text());
        request.add("globals", bridge.encode(globals));
        execute(request, "result");
    }

    @Override public boolean invoke(InvocationContext invocation) throws Exception {
        if (!invocation.hook().isPresent()) return false;
        JsonObject request = new JsonObject();
        request.addProperty("kind", "run");
        request.addProperty("function", invocation.hook().get());
        request.add("globals", bridge.encode(invocation.bindings()));
        request.add("event", bridge.encode(invocation.event().orElse(null)));
        return !execute(request, "result").get("missing").getAsBoolean();
    }

    private JsonObject execute(JsonObject request, String expected) throws Exception {
        boolean standalone = depth == 0;
        if (standalone) deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CnpcScripting.eventTimeoutMillis);
        depth++;
        try {
            process.send(request);
            JsonObject result = response(expected);
            if (result.has("output")) { page.stdout().write(result.get("output").getAsString()); page.stdout().flush(); }
            if (result.has("error")) {
                IllegalStateException failure = new IllegalStateException(result.get("error").getAsString());
                if (result.has("line")) source.reportLine(page, result.get("line").getAsInt(),
                        result.get("column").getAsInt(), failure.getMessage(), failure);
                throw failure;
            }
            return result;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw interrupted;
        } finally {
            depth--;
            if (standalone && !expected.equals("callback_result")) bridge.clear();
        }
    }

    private JsonObject response(String expected) throws IOException, InterruptedException {
        while (true) {
            JsonObject message = process.receive(deadline);
            String kind = message.get("kind").getAsString();
            if (kind.equals(expected)) return message;
            if (!kind.equals("rpc")) throw new IOException("Unexpected Python message: " + kind);
            JsonObject reply = new JsonObject();
            try { reply.add("value", bridge.dispatch(message)); }
            catch (ReflectiveOperationException | IllegalArgumentException exception) { reply.addProperty("error", exception.toString()); }
            process.send(reply);
        }
    }

    private Object callback(long id, String method, Object[] arguments, Class<?> returnType) throws Exception {
        if (CustomNpcs.Server == null || !CustomNpcs.Server.isCallingFromMinecraftThread())
            throw new IllegalStateException("Python callbacks require the server main thread; use cnpc_async only for data.");
        if (process == null || !page.scope().isAlive()) throw new IllegalStateException("Python callback belongs to a closed/reloaded script.");
        JsonObject request = new JsonObject();
        request.addProperty("kind", "callback"); request.addProperty("id", id); request.addProperty("method", method);
        if (depth == 0) {
            InvocationContext current = ScriptHostApi.currentInvocation().orElseThrow(() -> new IllegalStateException("Callback requires a host invocation"));
            if (current.pageContext().scope() != page.scope()) throw new IllegalStateException("Callback belongs to another script scope");
            request.add("globals", bridge.encode(current.bindings()));
        }
        JsonArray args = new JsonArray();
        if (arguments != null) for (Object arg : arguments) args.add(bridge.encode(arg));
        request.add("args", args);
        boolean standalone = depth == 0;
        try {
            JsonObject result = execute(request, "callback_result");
            return returnType == void.class ? null : bridge.convertResult(result.get("value"), returnType);
        } finally { if (standalone) bridge.clear(); }
    }

    @Override public void close() {
        if (cleanup != null) cleanup.clean();
        if (process != null) process.close();
        cleanup = null; process = null; source = null;
        bridge.clear();
    }
}
