package top.cnpcscripting.engine;

import noppes.npcs.CustomNpcs;
import noppes.npcs.controllers.IScriptExecutor;
import top.cnpcplus.script.ScriptDiagnostics;
import noppes.npcs.controllers.ScriptContainer;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.HashSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/** Shared CNPC lifecycle only. Compilation and invocation stay in the language modules. */
public abstract class JvmExecutor implements IScriptExecutor {
    private static final Set<JvmExecutor> LIVE = Collections.newSetFromMap(new WeakHashMap<>());
    protected Map<String, Object> globals = Map.of();
    protected String code = "";
    protected final StringWriter output = new StringWriter();
    protected final PrintWriter writer = new PrintWriter(output, true);
    private final Set<String> unknown = new HashSet<>();
    private boolean initialized, errored;

    @Override public final void initialize(String language, Map<String, Object> globals) {
        this.globals = new HashMap<>(globals);
    }

    @Override public final void setScript(String source) {
        close();
        code = source;
        errored = false;
        unknown.clear();
        synchronized (LIVE) { LIVE.add(this); }
    }

    @Override public final String run(String hook, Object event) {
        if (errored || unknown.contains(hook)) return "";
        output.getBuffer().setLength(0);
        try {
            if (CustomNpcs.Server == null || !CustomNpcs.Server.isSameThread())
                throw new IllegalStateException("Java/CNPC API access requires the server main thread.");
            if (!initialized) {
                compile();
                initialized = true;
            }
            if (!invoke(hook, event)) unknown.add(hook);
        } catch (Exception | LinkageError | AssertionError failure) {
            errored = true;
            ScriptDiagnostics.capture(ScriptContainer.Current, failure);
            failure.printStackTrace(writer);
            close();
        }
        writer.flush();
        return output.toString();
    }

    protected abstract void compile() throws Exception;
    protected abstract boolean invoke(String hook, Object event) throws Exception;
    protected abstract void release();

    @Override public final boolean isErrored() { return errored; }
    @Override public final boolean isInit() { return initialized; }
    @Override public final boolean isUnknownFunction(String name) { return unknown.contains(name); }

    @Override public final void close() {
        release();
        initialized = false;
        synchronized (LIVE) { LIVE.remove(this); }
    }

    public static void closeAll() {
        synchronized (LIVE) { for (JvmExecutor executor : LIVE.toArray(JvmExecutor[]::new)) executor.close(); }
    }
}
