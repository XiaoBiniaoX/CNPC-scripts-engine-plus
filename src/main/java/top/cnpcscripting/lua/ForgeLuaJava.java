package top.cnpcscripting.lua;

import top.cnpcscripting.internal.luaj.vm2.lib.jse.LuajavaLib;

/** LuaJ defaults to the system loader, which cannot see Forge mod APIs. */
public final class ForgeLuaJava extends LuajavaLib {
    @Override protected Class<?> classForName(String name) throws ClassNotFoundException {
        return Class.forName(name, true, ForgeLuaJava.class.getClassLoader());
    }
}
