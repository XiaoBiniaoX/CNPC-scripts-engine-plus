package top.cnpcscripting.javaengine;

import top.cnpcscripting.engine.JvmExecutor;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Comparator;
import java.util.Arrays;
import java.util.Map;
import javax.script.ScriptException;

public final class JavaExecutor extends JvmExecutor {
    private JavaScriptBase instance;

    @Override protected void compile() throws Exception {
        var result = JavaCompilation.compile(code, JavaCompilation.bindingTypes(globals));
        if (result.hasErrors()) {
            var problem = result.problems().stream().filter(JavaCompilation.Problem::error).findFirst().orElseThrow();
            int line = 1;
            for (int i = 0; i < problem.offset(); i++) if (code.charAt(i) == '\n') line++;
            throw new ScriptException(problem.message(), "Script", line);
        }
        ClassLoader loader = new PageLoader(result.classes());
        instance = (JavaScriptBase) loader.loadClass(JavaCompilation.PAGE).getDeclaredConstructor().newInstance();
        instance.out = writer;
        for (var entry : globals.entrySet()) instance.getClass().getField(entry.getKey()).set(instance, entry.getValue());
    }

    @Override protected boolean invoke(String hook, Object event) throws Exception {
        Method method = Arrays.stream(instance.getClass().getMethods())
                .filter(candidate -> candidate.getName().equals(hook) && candidate.getParameterCount() == 1
                        && (event == null || candidate.getParameterTypes()[0].isInstance(event)))
                .max(Comparator.comparingInt(candidate -> specificity(candidate.getParameterTypes()[0])))
                .orElse(null);
        if (method == null) return false;
        try {
            method.invoke(instance, event);
        } catch (InvocationTargetException failure) {
            if (failure.getCause() instanceof Exception exception) throw exception;
            if (failure.getCause() instanceof Error error) throw error;
            throw failure;
        }
        return true;
    }

    private static int specificity(Class<?> type) {
        int depth = 0;
        for (Class<?> current = type; current != null; current = current.getSuperclass()) depth++;
        return depth;
    }

    @Override protected void release() { instance = null; }

    private static final class PageLoader extends ClassLoader {
        private final Map<String, byte[]> classes;
        PageLoader(Map<String, byte[]> classes) {
            super(JavaExecutor.class.getClassLoader());
            this.classes = classes;
        }
        @Override protected Class<?> findClass(String name) throws ClassNotFoundException {
            byte[] bytes = classes.get(name);
            if (bytes == null) throw new ClassNotFoundException(name);
            return defineClass(name, bytes, 0, bytes.length);
        }
    }
}
