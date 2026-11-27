package top.cnpcscripting.engine;

import java.util.Arrays;
import java.util.List;
import java.util.Collections;
import bin.cnpcplus.api.script.LanguageDescriptor;
import bin.cnpcplus.api.script.ScriptHostApi;
import bin.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.editor.LanguageCompletion;
import top.cnpcscripting.python.PythonLanguage;
import top.cnpcscripting.javaengine.JavaLanguage;
import top.cnpcscripting.groovy.GroovyLanguage;
import top.cnpcscripting.lua.LuaLanguage;
import top.cnpcscripting.es2021.Es2021Language;

public final class Languages {
    private static final List<LanguageModule> MODULES = Arrays.asList(new PythonLanguage(),
            new JavaLanguage(), new GroovyLanguage(), new LuaLanguage(), new Es2021Language());
    private Languages() {}
    public static LanguageModule find(String name) {
        return MODULES.stream().filter(m -> m.name().equalsIgnoreCase(name) || m.id().equalsIgnoreCase(name)).findFirst().orElse(null);
    }
    public static void register() {
        if (ScriptHostApi.apiMajor() != 1 || ScriptHostApi.apiMinor() < 1)
            throw new IllegalStateException("CNPC Scripts Engine Plus requires CNPCplus script host API 1.1");
        for (LanguageModule module : MODULES) {
            String key = module.extension().substring(1);
            String version = key.equals("py") ? "3.15" : key.equals("java") ? "8"
                    : key.equals("groovy") ? "4" : key.equals("lua") ? "5.2" : "2021";
            String description = key.equals("py") ? "python" : key.equals("es2021.js") ? "es2021" : key;
            ScriptHostApi.registerLanguage(new LanguageDescriptor(module.id(), module.name(), "",
                    Collections.singleton(module.name()), Collections.singletonList(module.extension()), version,
                    "cnpcscripting.engine." + description + ".pros", "cnpcscripting.engine." + description + ".cons"), module::createRuntime);
            LanguageCompletion.register(module);
            ScriptCheckApi.registerLanguageChecker(module.id(), module::check);
        }
    }
}
