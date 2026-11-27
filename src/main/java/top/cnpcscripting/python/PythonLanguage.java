package top.cnpcscripting.python;

import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

public final class PythonLanguage implements LanguageModule {
    public static final String NAME = "Python 3.15";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".py"; }
    @Override public ScriptRuntime createRuntime(PageContext context) { return new PythonExecutor(context); }
    @Override public String template(String hook, String eventContext) { return "def " + hook + "(event):\n    pass\n"; }
    @Override public ScriptCheckApi.Status check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        return PythonStaticCheck.check(source, reporter);
    }
}
