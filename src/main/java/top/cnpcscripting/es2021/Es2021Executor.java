package top.cnpcscripting.es2021;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import top.cnpcscripting.engine.JvmExecutor;
import bin.cnpcplus.api.script.PageContext;
import org.graalvm.polyglot.PolyglotException;
import com.oracle.js.parser.ParserException;
import com.oracle.js.parser.Token;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

public final class Es2021Executor extends JvmExecutor {
    private final ByteArrayOutputStream console = new ByteArrayOutputStream();
    private Context context;
    private Value hooks;
    public Es2021Executor(PageContext page) { super(page); }

    @Override protected void compile() {
        Source source = Es2021Runtime.source(code);
        boolean module = source.getMimeType().endsWith("+module");
        if (module) Es2021Runtime.checkModule(source.getName(), code);
        Context.Builder builder = Es2021Runtime.builder().allowAllAccess(true).out(console).err(console);
        if (module) builder.fileSystem(PageModuleFileSystem.create(code));
        context = builder.build();
        try {
            Value bindings = context.getBindings("js");
            bind();
            if (module) {
                context.eval("js", "import('./.cnpcscripting-page.mjs').then(ns => globalThis.__cnpcscriptingExports = ns)");
                hooks = bindings.getMember("__cnpcscriptingExports");
                if (hooks == null) throw new IllegalStateException("ES2021 module did not finish loading");
                bindings.removeMember("__cnpcscriptingExports");
            } else {
                context.eval(source);
                hooks = bindings;
            }
        } finally {
            flushConsole();
        }
    }

    @Override protected void bind() {
            Value bindings = context.getBindings("js");
            Value javaType = context.eval("js", "Java.type");
            // Retain every CNPC/external-mod binding, including Java constant classes.
            globals.forEach((name, value) -> bindings.putMember(name,
                    value instanceof Class<?> type ? javaType.execute(type.getTypeName()) : value));
            for (String name : new String[]{"log", "dump"}) {
                if (globals.get(name) instanceof java.util.function.Consumer<?> callback) {
                    @SuppressWarnings("unchecked") java.util.function.Consumer<Object> consumer = (java.util.function.Consumer<Object>) callback;
                    bindings.putMember(name, (ProxyExecutable) args -> {
                        consumer.accept(args.length == 0 ? null : args[0].as(Object.class));
                        return null;
                    });
                    continue;
                }
                if (!(globals.get(name) instanceof Function<?, ?> callback)) continue;
                @SuppressWarnings("unchecked") Function<Object, ?> function = (Function<Object, ?>) callback;
                bindings.putMember(name, (ProxyExecutable) args ->
                        function.apply(args.length == 0 ? null : args[0].as(Object.class)));
            }
    }

    @Override protected boolean invoke(String hook, Object event) {
        Value bindings = context.getBindings("js");
        boolean hadEvent = bindings.hasMember("event");
        Value previousEvent = bindings.getMember("event");
        bindings.putMember("event", event);
        try {
            Value function = hooks.getMember(hook);
            if (function == null) return false;
            if (!function.canExecute()) throw new IllegalStateException("Hook is not callable: " + hook);
            function.execute(event);
            return true;
        } finally {
            if (hadEvent) bindings.putMember("event", previousEvent);
            else bindings.removeMember("event");
            flushConsole();
        }
    }

    @Override protected void diagnose(Throwable failure) {
        if (failure instanceof ParserException parser) {
            source.report(page, parser.getPosition(), Math.max(1, Token.descLength(parser.getToken())), failure.getMessage(), failure);
        } else if (failure instanceof PolyglotException polyglot) {
            var location = polyglot.getSourceLocation();
            if (location != null && location.isAvailable() && code.contentEquals(location.getSource().getCharacters()))
                source.report(page, location.getCharIndex(), location.getCharLength(), failure.getMessage(), failure);
        }
    }

    private void flushConsole() {
        writer.print(new String(console.toByteArray(), StandardCharsets.UTF_8));
        console.reset();
    }

    @Override protected void release() {
        hooks = null;
        if (context == null) return;
        try {
            context.close(true);
        } finally {
            context = null;
            flushConsole();
        }
    }
}
