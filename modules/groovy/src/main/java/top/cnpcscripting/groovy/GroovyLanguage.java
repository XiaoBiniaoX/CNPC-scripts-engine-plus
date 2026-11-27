package top.cnpcscripting.groovy;

import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

public final class GroovyLanguage implements LanguageModule {
    public static final String NAME = "Groovy 4.x";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".groovy"; }
    @Override public ScriptExecutor createExecutor() { return new GroovyExecutor(); }
    @Override public String template(top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor hook) { return "def " + hook.name() + "(event) {\n}\n"; }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        GroovySyntaxCheck.check(source, reporter);
    }
}
