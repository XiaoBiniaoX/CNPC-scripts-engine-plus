package top.cnpcscripting.zergatul;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Type;
import top.cnpcscripting.internal.zergatul.compiler.CompilationParameters;
import top.cnpcscripting.internal.zergatul.compiler.CompilationParametersBuilder;
import top.cnpcscripting.internal.zergatul.compiler.JavaInteropPolicy;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.Map;

import static org.objectweb.asm.Opcodes.*;

/** One typed root per page: bind the actual CNPC globals, including other mods' objects. */
final class ZergatulBindings extends ClassLoader {
    private final Class<?> root;

    ZergatulBindings(Map<String, ?> globals) {
        super(ZergatulBindings.class.getClassLoader());
        ClassWriter writer = new ClassWriter(0);
        String name = "top/cnpcscripting/generated/ZergatulGlobals";
        writer.visit(V17, ACC_PUBLIC, name, null, "java/lang/Object", null);
        globals.forEach((key, value) -> {
            if (!key.matches("[A-Za-z_$][A-Za-z0-9_$]*"))
                throw new IllegalArgumentException("Invalid Zergatul global name: " + key);
            Class<?> type = value == null ? Object.class : publicType(value.getClass());
            writer.visitField(ACC_PUBLIC | ACC_STATIC, key, Type.getDescriptor(type), null, null).visitEnd();
        });
        writer.visitEnd();
        byte[] bytes = writer.toByteArray();
        root = defineClass(name.replace('/', '.'), bytes, 0, bytes.length);
    }

    private static Class<?> publicType(Class<?> type) {
        if (Modifier.isPublic(type.getModifiers()) && (type.getEnclosingClass() == null
                || Modifier.isPublic(type.getEnclosingClass().getModifiers()))) return type;
        for (Class<?> contract : type.getInterfaces())
            if (Modifier.isPublic(contract.getModifiers())) return contract;
        return type.getSuperclass() == null ? Object.class : publicType(type.getSuperclass());
    }

    void bind(Map<String, ?> globals) throws ReflectiveOperationException {
        for (var entry : globals.entrySet()) root.getField(entry.getKey()).set(null, entry.getValue());
    }

    CompilationParameters parameters() {
        return new CompilationParametersBuilder().setRoot(root).setSourceFile("Script.zs").emitLineNumbers(true)
                .setPolicy(new JavaInteropPolicy() {
                    @Override public boolean isMethodVisible(Method method) { return true; }
                    @Override public boolean isJavaTypeUsageAllowed() { return true; }
                    @Override public String getJavaTypeUsageError() { return ""; }
                    @Override public ClassLoader getClassLoader() { return ZergatulBindings.this; }
                }).build();
    }
}
