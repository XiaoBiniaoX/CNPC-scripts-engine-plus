package top.cnpcscripting.groovy;

import noppes.npcs.controllers.IScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

public final class GroovyLanguage implements LanguageModule {
    public static final String NAME = "Groovy 4.x";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".groovy"; }
    @Override public IScriptExecutor createExecutor() { return new GroovyExecutor(); }
    @Override public String template(String hook, String eventContext) { return "def " + hook + "(event) {\n}\n"; }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        GroovySyntaxCheck.check(source, reporter);
    }
}
