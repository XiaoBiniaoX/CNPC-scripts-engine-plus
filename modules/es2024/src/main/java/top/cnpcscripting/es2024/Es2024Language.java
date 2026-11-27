package top.cnpcscripting.es2024;

import noppes.npcs.controllers.IScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

/** Separate registration; never installs a javax.script JavaScript provider. */
public final class Es2024Language implements LanguageModule {
    public static final String NAME = "ES2024 (GraalJS)";

    @Override public String name() { return NAME; }
    @Override public String extension() { return ".es2024.js"; }
    @Override public IScriptExecutor createExecutor() { return new Es2024Executor(); }
    @Override public String template(String hook, String context) { return "function " + hook + "(event) {\n}\n"; }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        Es2024SyntaxCheck.check(source, reporter);
    }
}
