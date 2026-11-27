package top.cnpcscripting.groovy;

import groovy.lang.Binding;
import groovy.lang.Closure;
import groovy.lang.GroovyClassLoader;
import groovy.lang.Script;
import org.codehaus.groovy.control.CompilerConfiguration;
import top.cnpcscripting.engine.JvmExecutor;

import java.io.IOException;
import java.util.HashMap;

public final class GroovyExecutor extends JvmExecutor {
    private GroovyClassLoader loader;
    private Script script;

    @Override protected void compile() throws ReflectiveOperationException {
        CompilerConfiguration configuration = new CompilerConfiguration();
        configuration.setTargetBytecode("17");
        // Normal Groovy runtime: no SecureASTCustomizer, field filter or object proxy.
        loader = new GroovyClassLoader(GroovyExecutor.class.getClassLoader(), configuration);
        Class<?> type = loader.parseClass(code, "Script.groovy");
        script = (Script) type.getDeclaredConstructor().newInstance();
        Binding binding = new Binding(new HashMap<>(globals));
        binding.setVariable("out", writer);
        script.setBinding(binding);
        script.run();
    }

    @Override protected boolean invoke(String hook, Object event) {
        if (!script.getMetaClass().respondsTo(script, hook, new Object[]{event}).isEmpty()) {
            script.invokeMethod(hook, new Object[]{event});
            return true;
        }
        if (script.getBinding().hasVariable(hook) && script.getBinding().getVariable(hook) instanceof Closure<?> closure) {
            closure.call(event);
            return true;
        }
        return false;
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
