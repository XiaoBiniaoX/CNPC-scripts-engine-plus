package top.cnpcscripting.python;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import noppes.npcs.CustomNpcs;
import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcscripting.CnpcScripting;

import java.io.IOException;
import java.lang.ref.Cleaner;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.TimeUnit;

public final class PythonExecutor implements ScriptExecutor {
    private static final Cleaner CLEANER = Cleaner.create();
    private static final Set<PythonExecutor> LIVE = Collections.newSetFromMap(new WeakHashMap<>());
    private final HostBridge bridge = new HostBridge(this::callback);
    private final Set<String> unknown = new HashSet<>();
    private Map<String, Object> globals = Map.of();
    private String code = "";
    private PythonProcess process;
    private Cleaner.Cleanable cleanup;
    private boolean init;
    private boolean errored;
    private int depth;
    private long deadline;

    @Override public void initialize(String language, Map<String, Object> globals) {
        this.globals = new HashMap<>(globals);
        synchronized (LIVE) { LIVE.add(this); }
    }

    @Override public void setScript(String fullScriptCode) {
        close();
        code = fullScriptCode;
        errored = false;
        unknown.clear();
        synchronized (LIVE) { LIVE.add(this); }
    }

    @Override public String run(String functionName, Object event) {
        if (errored || unknown.contains(functionName)) return "";
        if (CustomNpcs.Server == null || !CustomNpcs.Server.isSameThread()) {
            errored = true;
            return "Python 3.15: Java/CNPC API access requires the server main thread.";
        }
        try {
            if (process == null) {
                process = new PythonProcess("/python/cnpc_worker.py");
                Process child = process.process;
                cleanup = CLEANER.register(this, child::destroyForcibly);
                JsonObject ready = process.receive(System.nanoTime() + TimeUnit.SECONDS.toNanos(10));
                if (!ready.get("kind").getAsString().equals("ready") || !ready.get("version").getAsString().startsWith("3.15."))
                    throw new IOException("Expected CPython 3.15, received " + ready);
            }
            bridge.clear();
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CnpcScripting.TIMEOUT_MS.get());
            JsonObject request = new JsonObject();
            request.addProperty("kind", "run");
            if (!init) request.addProperty("code", code);
            request.addProperty("function", functionName);
            request.add("globals", bridge.encode(globals));
            request.add("event", bridge.encode(event));
            depth++;
            process.send(request);
            JsonObject result = response("result");
            String output = result.get("output").getAsString();
            if (result.has("error")) {
                errored = true;
                close();
                return output + result.get("error").getAsString();
            }
            init = true;
            if (result.get("missing").getAsBoolean()) unknown.add(functionName);
            return output;
        } catch (IOException | RuntimeException exception) {
            errored = true;
            close();
            return "Python 3.15: " + exception.getMessage();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            errored = true;
            close();
            return "Python 3.15: event interrupted.";
        } finally {
            depth = 0;
            bridge.clear();
        }
    }

    private JsonObject response(String expected) throws IOException, InterruptedException {
        while (true) {
            JsonObject message = process.receive(deadline);
            String kind = message.get("kind").getAsString();
            if (kind.equals(expected)) return message;
            if (!kind.equals("rpc")) throw new IOException("Unexpected Python message: " + kind);
            JsonObject reply = new JsonObject();
            try {
                reply.add("value", bridge.dispatch(message));
            } catch (ReflectiveOperationException | IllegalArgumentException exception) {
                reply.addProperty("error", exception.toString());
            }
            process.send(reply);
        }
    }

    private Object callback(long id, String method, Object[] arguments, Class<?> returnType) throws Exception {
        if (CustomNpcs.Server == null || !CustomNpcs.Server.isSameThread())
            throw new IllegalStateException("Python callbacks require the server main thread; use cnpc_async only for data.");
        if (process == null || errored) throw new IllegalStateException("Python callback belongs to a closed/reloaded script.");
        boolean standalone = depth == 0;
        if (standalone) {
            bridge.clear();
            deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(CnpcScripting.TIMEOUT_MS.get());
        }
        depth++;
        try {
            JsonObject request = new JsonObject();
            request.addProperty("kind", "callback");
            request.addProperty("id", id);
            request.addProperty("method", method);
            JsonArray args = new JsonArray();
            if (arguments != null) for (Object arg : arguments) args.add(bridge.encode(arg));
            request.add("args", args);
            process.send(request);
            JsonObject result = response("callback_result");
            if (result.has("error")) throw new IllegalArgumentException(result.get("error").getAsString());
            return returnType == void.class ? null : bridge.convertResult(result.get("value"), returnType);
        } catch (IOException | InterruptedException failure) {
            errored = true;
            close();
            throw failure;
        } finally {
            depth--;
            if (standalone) bridge.clear();
        }
    }

    @Override public boolean isErrored() { return errored; }
    @Override public boolean isInit() { return init; }
    @Override public boolean isUnknownFunction(String name) { return unknown.contains(name); }

    @Override public void close() {
        if (cleanup != null) cleanup.clean();
        if (process != null) process.close();
        cleanup = null;
        process = null;
        init = false;
        bridge.clear();
        synchronized (LIVE) { LIVE.remove(this); }
    }

    public static void closeAll() {
        synchronized (LIVE) {
            for (PythonExecutor executor : LIVE.toArray(PythonExecutor[]::new)) executor.close();
        }
    }
}
