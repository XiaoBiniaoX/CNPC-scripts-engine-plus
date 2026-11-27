package top.cnpcscripting.es2021;

import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

/** Separate registration; never installs a javax.script JavaScript provider. */
public final class Es2021Language implements LanguageModule {
    public static final String NAME = "ES2021 (GraalJS)";

    @Override public String name() { return NAME; }
    @Override public String extension() { return ".es2021.js"; }
    @Override public ScriptRuntime createRuntime(PageContext context) { return new Es2021Executor(context); }
    @Override public String template(String hook, String context) { return "function " + hook + "(event) {\n}\n"; }
    @Override public ScriptCheckApi.Status check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        Es2021SyntaxCheck.check(source, reporter);
        return ScriptCheckApi.Status.SUCCESS;
    }
}
