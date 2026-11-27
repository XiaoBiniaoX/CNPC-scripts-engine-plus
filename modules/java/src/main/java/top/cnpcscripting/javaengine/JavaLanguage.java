package top.cnpcscripting.javaengine;

import noppes.npcs.controllers.IScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.engine.EventTypes;

public final class JavaLanguage implements LanguageModule {
    public static final String NAME = "Java";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".java"; }
    @Override public IScriptExecutor createExecutor() { return new JavaExecutor(); }
    @Override public String template(String hook, String eventContext) {
        return "public void " + hook + "(" + EventTypes.name(hook, eventContext) + " event) {\n}\n";
    }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        JavaSyntaxCheck.check(source, reporter);
    }
}
