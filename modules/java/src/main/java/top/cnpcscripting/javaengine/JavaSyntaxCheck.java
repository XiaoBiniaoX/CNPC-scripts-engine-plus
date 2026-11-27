package top.cnpcscripting.javaengine;

import noppes.npcs.controllers.ScriptContainer;
import top.cnpcplus.api.script.ScriptCheckApi;

/** Compile to bytes only. No class loading, constructors, initializers or annotation processors. */
final class JavaSyntaxCheck {
    private JavaSyntaxCheck() {}

    static void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        // CNPCplus binds its tools into Data at class initialization, on both physical sides.
        var result = JavaCompilation.compile(source.text(), JavaCompilation.bindingTypes(ScriptContainer.Data));
        for (var problem : result.problems()) {
            reporter.report(problem.error() ? ScriptCheckApi.Severity.ERROR : ScriptCheckApi.Severity.WARN,
                    problem.offset(), problem.length(), "cnpcscripting.check.finding", "Java: " + problem.message());
        }
    }
}
