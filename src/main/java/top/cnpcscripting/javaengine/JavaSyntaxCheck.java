package top.cnpcscripting.javaengine;

import bin.cnpcplus.api.script.ScriptCheckApi;
import bin.cnpcplus.api.script.ScriptMetadataApi;
import java.util.LinkedHashMap;

/** Compile to bytes only. No class loading, constructors, initializers or annotation processors. */
final class JavaSyntaxCheck {
    private JavaSyntaxCheck() {}

    static void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        var types = new LinkedHashMap<String, Class<?>>();
        var metadata = new ScriptMetadataApi.MetadataContext("UNKNOWN", source.language(), source.globals());
        for (var global : ScriptMetadataApi.globals(metadata)) {
            if (global.name().equals("log") || global.name().equals("dump") || global.invocationOnly()
                    || ScriptMetadataApi.UNKNOWN.equals(global.typeName())) continue;
            try { types.put(global.name(), Class.forName(global.typeName(), false, JavaSyntaxCheck.class.getClassLoader())); }
            catch (ClassNotFoundException missing) { /* Unknown external bindings cannot be inferred. */ }
        }
        var result = JavaCompilation.compile(source.text(), types);
        for (var problem : result.problems()) {
            reporter.report(problem.error() ? ScriptCheckApi.Severity.ERROR : ScriptCheckApi.Severity.WARN,
                    problem.offset(), problem.length(), "cnpcscripting.check.finding", "Java: " + problem.message());
        }
    }
}
