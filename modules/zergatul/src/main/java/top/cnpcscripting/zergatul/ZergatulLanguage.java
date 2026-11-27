package top.cnpcscripting.zergatul;

import top.cnpcscripting.api.ScriptExecutor;
import noppes.npcs.controllers.ScriptContainer;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor;
import top.cnpcscripting.internal.zergatul.analysis.Analyzer;

import java.util.HashMap;
import java.util.function.Function;

public final class ZergatulLanguage implements LanguageModule {
    public static final String NAME = "Zergatul";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".zs"; }
    @Override public ScriptExecutor createExecutor() { return new ZergatulExecutor(); }
    @Override public String template(HookDescriptor hook) {
        String type = hook.eventTypeName().isEmpty() ? "java.lang.Object" : hook.eventTypeName();
        return "void " + hook.name() + "(Java<" + type + "> event) {\n}\n";
    }
    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        // Analyze only: no script bytecode, static initializers, constructors or invocations.
        var globals = new HashMap<String, Object>(ScriptContainer.Data);
        globals.put("log", (Function<Object, Void>) ignored -> null);
        globals.put("dump", (Function<Object, String>) ignored -> "");
        var bindings = new ZergatulBindings(globals);
        var analysis = new Analyzer().analyze(source.text(), bindings.parameters());
        for (var finding : analysis.binderOutput().diagnostics()) {
            reporter.report(ScriptCheckApi.Severity.ERROR, finding.range.getPosition(), finding.range.getLength(),
                    "cnpcscripting.check.finding", "Zergatul: " + finding.message);
        }
    }
}
