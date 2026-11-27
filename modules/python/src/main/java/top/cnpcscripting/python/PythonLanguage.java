package top.cnpcscripting.python;

import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

public final class PythonLanguage implements LanguageModule {
    public static final String NAME = "Python 3.15";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".py"; }
    @Override public ScriptExecutor createExecutor() { return new PythonExecutor(); }
    @Override public String template(top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor hook) { return "def " + hook.name() + "(event):\n    pass\n"; }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        PythonStaticCheck.check(source, reporter);
    }
    @Override public void closeAll() { PythonExecutor.closeAll(); }
}
