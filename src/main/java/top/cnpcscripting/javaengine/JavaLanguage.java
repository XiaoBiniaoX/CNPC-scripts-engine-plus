package top.cnpcscripting.javaengine;

import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.engine.EventTypes;

public final class JavaLanguage implements LanguageModule {
    public static final String NAME = "Java";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".java"; }
    @Override public ScriptRuntime createRuntime(PageContext context) { return new JavaExecutor(context); }
    @Override public String template(String hook, String eventContext) {
        return "public void " + hook + "(" + EventTypes.name(hook, eventContext) + " event) {\n}\n";
    }
    @Override public ScriptCheckApi.Status check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        JavaSyntaxCheck.check(source, reporter);
        return ScriptCheckApi.Status.SUCCESS;
    }
}
