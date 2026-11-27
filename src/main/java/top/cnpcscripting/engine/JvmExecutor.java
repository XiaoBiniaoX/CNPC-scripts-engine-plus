package top.cnpcscripting.engine;

import bin.cnpcplus.api.script.InvocationContext;
import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.SourceBundle;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Map;

/** Language state only; the public host owns invocation, missing hooks and lifecycle. */
public abstract class JvmExecutor implements ScriptRuntime {
    protected final PageContext page;
    protected final PrintWriter writer;
    protected Map<String, Object> globals;
    protected RuntimeSource source;
    protected String code;

    protected JvmExecutor(PageContext page) {
        this.page = page;
        writer = new PrintWriter(page.stdout(), true);
    }

    @Override public final void load(SourceBundle bundle, Map<String, Object> globals) throws Exception {
        this.globals = new HashMap<>(globals);
        source = new RuntimeSource(bundle);
        code = source.text();
        try { compile(); }
        catch (Exception | LinkageError | AssertionError failure) { diagnose(failure); throw failure; }
        finally { writer.flush(); }
    }

    @Override public final boolean invoke(InvocationContext invocation) throws Exception {
        if (!invocation.hook().isPresent()) return false;
        Map<String, Object> previous = globals;
        globals = new HashMap<>(invocation.bindings());
        globals.remove("event");
        try {
            bind();
            return invoke(invocation.hook().get(), invocation.event().orElse(null));
        }
        catch (Exception | LinkageError | AssertionError failure) { diagnose(failure); throw failure; }
        finally { globals = previous; bind(); writer.flush(); }
    }

    protected void diagnose(Throwable failure) {}
    protected abstract void compile() throws Exception;
    protected abstract void bind() throws Exception;
    protected abstract boolean invoke(String hook, Object event) throws Exception;
    protected abstract void release();

    @Override public final void close() {
        try { release(); }
        finally { globals = null; code = null; source = null; writer.flush(); }
    }
}
