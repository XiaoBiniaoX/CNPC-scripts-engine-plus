package top.cnpcscripting.groovy;

import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

public final class GroovyLanguage implements LanguageModule {
    public static final String NAME = "Groovy 4.x";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".groovy"; }
    @Override public ScriptRuntime createRuntime(PageContext context) { return new GroovyExecutor(context); }
    @Override public String template(String hook, String eventContext) { return "def " + hook + "(event) {\n}\n"; }
    @Override public ScriptCheckApi.Status check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        GroovySyntaxCheck.check(source, reporter);
        return ScriptCheckApi.Status.SUCCESS;
    }
}
