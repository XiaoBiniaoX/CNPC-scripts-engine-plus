package top.cnpcscripting.python;

import noppes.npcs.controllers.IScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

public final class PythonLanguage implements LanguageModule {
    public static final String NAME = "Python 3.15";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".py"; }
    @Override public IScriptExecutor createExecutor() { return new PythonExecutor(); }
    @Override public String template(String hook, String eventContext) { return "def " + hook + "(event):\n    pass\n"; }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        PythonStaticCheck.check(source, reporter);
    }
    @Override public ScriptCheckApi.CheckState checkStatus(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        return PythonStaticCheck.check(source, reporter);
    }
    @Override public void closeAll() { PythonExecutor.closeAll(); }
}
