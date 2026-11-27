package verification;

import java.io.File;
import java.lang.reflect.*;
import java.util.*;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.event.FMLPostInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/** Temporary verification mod, compiled only by client_smoke.py, never shipped. */
@Mod(modid="engineplus_client_smoke", name="Engine Plus Client Smoke", version="1", clientSideOnly=true)
public final class ClientSmokeMod {
    private Object mc, gui;
    private int ticks, stage;
    @Mod.EventHandler public void ready(FMLPostInitializationEvent event) {
        FMLCommonHandler.instance().bus().register(this);
    }
    private static Object call(Object owner, String name, Object... args) throws Exception {
        Class<?> type = owner instanceof Class ? (Class<?>)owner : owner.getClass();
        for (Class<?> current = type; current != null; current = current.getSuperclass()) {
            for (Method method : current.getDeclaredMethods()) {
                if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
                method.setAccessible(true);
                return method.invoke(owner instanceof Class ? null : owner, args);
            }
        }
        throw new NoSuchMethodException(type.getName() + "." + name);
    }
    private static Field field(Object owner, String name) throws Exception {
        for (Class<?> current = owner.getClass(); current != null; current = current.getSuperclass()) {
            try { Field result = current.getDeclaredField(name); result.setAccessible(true); return result; }
            catch (NoSuchFieldException absent) { }
        }
        throw new NoSuchFieldException(name);
    }
    private void screenshot(String name) throws Exception {
        int width = field(mc, "field_71443_c").getInt(mc), height = field(mc, "field_71440_d").getInt(mc);
        call(Class.forName("net.minecraft.util.ScreenShotHelper"), "func_148259_a", new File("."), name + ".png", width, height,
                call(mc, "func_147110_a"));
    }
    @SubscribeEvent public void tick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || stage < 0) return;
        try {
            if (mc == null) mc = call(Class.forName("net.minecraft.client.Minecraft"), "func_71410_x");
            if (stage == 0) {
                Object screen = field(mc, "field_71462_r").get(mc);
                if (screen == null || !screen.getClass().getSimpleName().equals("GuiMainMenu")) return;
                System.out.println("ENGINEPLUS_CLIENT_MENU_PASS");
                Class<?> contract = Class.forName("noppes.npcs.controllers.IScriptHandler");
                List<Object> pages = new ArrayList<>();
                String[] language = {"ECMAScript"};
                Object handler = Proxy.newProxyInstance(contract.getClassLoader(), new Class<?>[]{contract}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "getScripts": return pages;
                        case "getLanguage": return language[0];
                        case "setLanguage": language[0] = (String)args[0]; return null;
                        case "getConsoleText": return Collections.emptyMap();
                        case "isClient": case "getEnabled": return true;
                        case "noticeString": case "toString": return "verification";
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        default: return null;
                    }
                });
                Object page = Class.forName("noppes.npcs.controllers.ScriptContainer").getConstructor(contract).newInstance(handler);
                pages.add(page);
                Object tag = Class.forName("net.minecraft.nbt.NBTTagCompound").newInstance();
                call(tag, "func_74778_a", "CNPCPlusLanguage", "cnpcscripting:es2021.js");
                call(page, "readFromNBT", tag);
                field(page, "script").set(page, "function interact(event) {\n    const value = event.npc?.getName() ?? 'NPC';\n    event.npc.say(value);\n}\n");
                gui = Class.forName("noppes.npcs.client.gui.script.GuiScriptInterface").newInstance();
                field(gui, "handler").set(gui, handler);
                Map<String,List<String>> languages = new LinkedHashMap<>();
                for (String name : Arrays.asList("ECMAScript", "Python 3.15", "Java", "Groovy 4.x", "Lua 5.2 (LuaJ)", "ES2021 (GraalJS)"))
                    languages.put(name, Collections.emptyList());
                field(gui, "languages").set(gui, languages);
                field(gui, "activeTab").setInt(gui, 1);
                call(mc, "func_147108_a", gui);
                if (call(gui, "getButton", 423) == null || call(gui, "getButton", 421) == null)
                    throw new AssertionError("Missing host language/check buttons");
                System.out.println("ENGINEPLUS_CLIENT_EDITOR_PASS");
                stage = 1; ticks = 0;
            } else if (++ticks == 10) {
                screenshot("editor");
                if (call(gui, "getButton", 423) == null) throw new AssertionError("Missing host language selector");
                System.out.println("ENGINEPLUS_CLIENT_LANGUAGE_CONTROL_PASS");
            } else if (ticks == 20) {
                screenshot("host-language-control");
                if (call(gui, "getScroll", 0) == null) throw new AssertionError("Missing native function sidebar");
                System.out.println("ENGINEPLUS_CLIENT_HOOK_SIDEBAR_PASS");
            } else if (ticks == 30) {
                screenshot("host-hook-sidebar");
                System.out.println("ENGINEPLUS_CLIENT_PASS");
                stage = -1;
                call(mc, "func_71400_g");
            }
        } catch (Throwable failure) {
            stage = -1;
            failure.printStackTrace();
            System.out.println("ENGINEPLUS_CLIENT_FAIL " + failure);
            try { call(mc, "func_71400_g"); } catch (Exception ignored) { }
        }
    }
}
