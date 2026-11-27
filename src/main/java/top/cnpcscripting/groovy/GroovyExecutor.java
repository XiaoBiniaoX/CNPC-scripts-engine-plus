package top.cnpcscripting.groovy;

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.control.CompilerConfiguration;
import top.cnpcscripting.engine.JvmExecutor;
import bin.cnpcplus.api.script.PageContext;
import org.codehaus.groovy.control.MultipleCompilationErrorsException;
import org.codehaus.groovy.control.messages.SyntaxErrorMessage;

import java.io.IOException;
import java.util.HashMap;

public final class GroovyExecutor extends JvmExecutor {
    private GroovyClassLoader loader;
    private Script script;
    public GroovyExecutor(PageContext page) { super(page); }

    @Override protected void compile() throws ReflectiveOperationException {
        CompilerConfiguration configuration = new CompilerConfiguration();
        configuration.setTargetBytecode("1.8");
        // Normal Groovy runtime: no SecureASTCustomizer, field filter or object proxy.
        loader = new GroovyClassLoader(GroovyExecutor.class.getClassLoader(), configuration);
        Class<?> type = loader.parseClass(code, "Script.groovy");
        script = (Script) type.getDeclaredConstructor().newInstance();
        Binding binding = new Binding(new HashMap<>(globals));
        binding.setVariable("out", writer);
        script.setBinding(binding);
        bind();
        script.run();
    }

    @Override protected void bind() {
        Binding binding = script.getBinding();
        globals.forEach(binding::setVariable);
        if (globals.get("log") instanceof java.util.function.Consumer<?> callback) {
            @SuppressWarnings("unchecked") java.util.function.Consumer<Object> consumer = (java.util.function.Consumer<Object>) callback;
            binding.setVariable("log", (java.util.function.Function<Object, Void>) value -> { consumer.accept(value); return null; });
        }
    }

    @Override protected boolean invoke(String hook, Object event) {
        Binding binding = script.getBinding();
        boolean hadEvent = binding.hasVariable("event");
        Object previousEvent = hadEvent ? binding.getVariable("event") : null;
        binding.setVariable("event", event);
        try {
        if (!script.getMetaClass().respondsTo(script, hook, new Object[]{event}).isEmpty()) {
            script.invokeMethod(hook, new Object[]{event});
            return true;
        }
        if (script.getBinding().hasVariable(hook) && script.getBinding().getVariable(hook) instanceof Closure<?> closure) {
            closure.call(event);
            return true;
        }
        return false;
        } finally {
            if (hadEvent) binding.setVariable("event", previousEvent);
            else binding.getVariables().remove("event");
        }
    }

    @Override protected void diagnose(Throwable failure) {
        if (failure instanceof MultipleCompilationErrorsException errors)
            for (Object message : errors.getErrorCollector().getErrors())
                if (message instanceof SyntaxErrorMessage syntax) {
                    var error = syntax.getCause();
                    source.reportLine(page, error.getStartLine(), error.getStartColumn(), error.getOriginalMessage(), failure);
                    return;
                }
        for (StackTraceElement frame : failure.getStackTrace()) if ("Script.groovy".equals(frame.getFileName())) {
            source.reportLine(page, frame.getLineNumber(), 1, failure.toString(), failure);
            return;
        }
    }

    @Override protected void release() {
        script = null;
        if (loader == null) return;
        loader.clearCache();
        try {
            loader.close();
        } catch (IOException failure) {
            writer.println("Could not close Groovy class loader: " + failure);
        }
        loader = null;
    }
}
