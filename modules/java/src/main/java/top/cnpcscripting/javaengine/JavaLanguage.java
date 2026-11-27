package top.cnpcscripting.javaengine;

import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor;

public final class JavaLanguage implements LanguageModule {
    public static final String NAME = "Java";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".java"; }
    @Override public ScriptExecutor createExecutor() { return new JavaExecutor(); }
    @Override public String template(HookDescriptor hook) {
        String type = hook.eventTypeName().isEmpty() ? "java.lang.Object" : hook.eventTypeName().replace('$', '.');
        return "public void " + hook.name() + "(" + type + " event) {\n}\n";
    }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        JavaSyntaxCheck.check(source, reporter);
    }
}
