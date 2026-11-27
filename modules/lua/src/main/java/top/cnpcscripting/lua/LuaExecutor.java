package top.cnpcscripting.lua;

import top.cnpcscripting.internal.luaj.vm2.Globals;
import top.cnpcscripting.internal.luaj.vm2.LuaValue;
import top.cnpcscripting.internal.luaj.vm2.Varargs;
import top.cnpcscripting.internal.luaj.vm2.lib.VarArgFunction;
import top.cnpcscripting.internal.luaj.vm2.lib.jse.CoerceJavaToLua;
import top.cnpcscripting.internal.luaj.vm2.lib.jse.CoerceLuaToJava;
import top.cnpcscripting.internal.luaj.vm2.lib.jse.JsePlatform;
import top.cnpcscripting.engine.JvmExecutor;

import java.util.function.Function;

public final class LuaExecutor extends JvmExecutor {
    private Globals environment;

    @Override protected void compile() {
        // Full JSE standard library, including io/os/package and unrestricted luajava.
        environment = JsePlatform.debugGlobals();
        environment.load(new ForgeLuaJava());
        globals.forEach((name, value) -> environment.set(name, CoerceJavaToLua.coerce(value)));
        for (String name : new String[]{"log", "dump"}) {
            if (!(globals.get(name) instanceof Function<?, ?> callback)) continue;
            @SuppressWarnings("unchecked") Function<Object, ?> function = (Function<Object, ?>) callback;
            environment.set(name, new VarArgFunction() {
                @Override public Varargs invoke(Varargs args) {
                    return CoerceJavaToLua.coerce(function.apply(CoerceLuaToJava.coerce(args.arg1(), Object.class)));
                }
            });
        }
        environment.set("print", new VarArgFunction() {
            @Override public Varargs invoke(Varargs args) {
                for (int i = 1; i <= args.narg(); i++) {
                    if (i > 1) writer.print('\t');
                    writer.print(environment.get("tostring").call(args.arg(i)).tojstring());
                }
                writer.println();
                return LuaValue.NONE;
            }
        });
        environment.load(code, "Script.lua").call();
    }

    @Override protected boolean invoke(String hook, Object event) {
        LuaValue function = environment.get(hook);
        if (function.isnil()) return false;
        function.call(CoerceJavaToLua.coerce(event));
        return true;
    }

    @Override protected void release() { environment = null; }
}
