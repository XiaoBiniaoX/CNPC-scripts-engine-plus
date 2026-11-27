package top.cnpcscripting.es2024;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import org.graalvm.polyglot.Value;
import org.graalvm.polyglot.proxy.ProxyExecutable;
import top.cnpcscripting.engine.JvmExecutor;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.function.Function;

public final class Es2024Executor extends JvmExecutor {
    private final ByteArrayOutputStream console = new ByteArrayOutputStream();
    private Context context;
    private Value hooks;

    @Override protected void compile() {
        context = Es2024Runtime.builder().allowAllAccess(true).out(console).err(console).build();
        try {
            Value bindings = context.getBindings("js");
            Value javaType = context.eval("js", "Java.type");
            // Retain every CNPC/external-mod binding, including Java constant classes.
            globals.forEach((name, value) -> bindings.putMember(name,
                    value instanceof Class<?> type ? javaType.execute(type.getTypeName()) : value));
            for (String name : new String[]{"log", "dump"}) {
                if (!(globals.get(name) instanceof Function<?, ?> callback)) continue;
                @SuppressWarnings("unchecked") Function<Object, ?> function = (Function<Object, ?>) callback;
                bindings.putMember(name, (ProxyExecutable) args ->
                        function.apply(args.length == 0 ? null : args[0].as(Object.class)));
            }
            Source source = Es2024Runtime.source(code);
            Value result = context.eval(source);
            hooks = source.getMimeType().endsWith("+module") ? result : bindings;
        } finally {
            flushConsole();
        }
    }

    @Override protected boolean invoke(String hook, Object event) {
        try {
            Value function = hooks.getMember(hook);
            if (function == null || !function.canExecute()) return false;
            function.execute(event);
            return true;
        } finally {
            flushConsole();
        }
    }

    private void flushConsole() {
        writer.print(console.toString(StandardCharsets.UTF_8));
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
