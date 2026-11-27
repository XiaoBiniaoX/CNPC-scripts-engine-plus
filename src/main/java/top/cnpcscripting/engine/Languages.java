package top.cnpcscripting.engine;

import noppes.npcs.controllers.ScriptController;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcplus.api.script.ScriptPageApi;
import top.cnpcscripting.api.ScriptPage;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.groovy.GroovyLanguage;
import top.cnpcscripting.javaengine.JavaLanguage;
import top.cnpcscripting.python.PythonLanguage;
import top.cnpcscripting.lua.LuaLanguage;
import top.cnpcscripting.zergatul.ZergatulLanguage;
import top.cnpcscripting.es2024.Es2024Language;
import top.cnpcscripting.editor.LanguageCompletion;
import top.cnpcscripting.editor.LanguageEditor;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

public final class Languages {
    private static final List<LanguageModule> MODULES = List.of(
            new PythonLanguage(), new JavaLanguage(), new GroovyLanguage(), new ZergatulLanguage(), new LuaLanguage(),
            new Es2024Language());

    private Languages() {}

    public static LanguageModule find(String name) {
        return MODULES.stream().filter(module -> module.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    public static void register(ScriptController controller) {
        for (LanguageModule module : MODULES) {
            controller.languages.put(module.name(), module.extension());
            controller.executorProviders.put(module.name().toLowerCase(Locale.ROOT), module::createExecutor);
        }
    }

    public static void registerChecks() {
        ScriptPageApi.registerLanguageResolver("cnpcscripting:page-language", (page, handler) ->
                Optional.of(((ScriptPage) page).cnpcscripting$language()).filter(language -> !language.isBlank()));
        for (LanguageModule module : MODULES) {
            LanguageCompletion.register(module);
            LanguageEditor.register(module);
            ScriptCheckApi.registerStatus("cnpcscripting:" + module.extension().substring(1),
                    Set.of(module.name()), module::checkStatus);
        }
    }

    public static void closeAll() { MODULES.forEach(LanguageModule::closeAll); }
}
