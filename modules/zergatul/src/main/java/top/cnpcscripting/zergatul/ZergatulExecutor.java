package top.cnpcscripting.zergatul;

import top.cnpcscripting.engine.JvmExecutor;
import top.cnpcscripting.internal.zergatul.compiler.Compiler;

import javax.script.ScriptException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Arrays;

public final class ZergatulExecutor extends JvmExecutor {
    private Runnable program;

    @Override protected void compile() throws Exception {
        var bindings = new ZergatulBindings(globals);
        bindings.bind(globals);
        var result = new Compiler(bindings.parameters()).compileInstance(code);
        if (!result.isSuccess()) {
            var finding = result.getDiagnostics().get(0);
            throw new ScriptException(finding.message, "Script.zs", finding.range.getLine1());
        }
        program = result.getProgram();
        program.run();
    }

    @Override protected boolean invoke(String hook, Object event) throws Exception {
        // Native Zergatul top-level functions are emitted as public static methods.
        Method method = Arrays.stream(program.getClass().getDeclaredMethods())
                .filter(candidate -> Modifier.isStatic(candidate.getModifiers()) && candidate.getName().equals(hook)
                        && candidate.getParameterCount() == 1 && (event == null || candidate.getParameterTypes()[0].isInstance(event)))
                .reduce((a, b) -> a.getParameterTypes()[0].isAssignableFrom(b.getParameterTypes()[0]) ? b : a).orElse(null);
        if (method == null) return false;
        try {
            method.invoke(null, event);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception exception) throw exception;
            if (failure.getCause() instanceof Error error) throw error;
            throw failure;
        }
        return true;
    }

    @Override protected void release() { program = null; }
}
