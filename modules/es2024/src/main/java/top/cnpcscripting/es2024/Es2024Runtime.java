package top.cnpcscripting.es2024;

import net.neoforged.fml.loading.FMLPaths;
import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;

/** Execution and parse-only checking use the same ECMAScript version/source kind. */
final class Es2024Runtime {
    private Es2024Runtime() {}

    static Context.Builder builder() {
        return Context.newBuilder("js")
                .hostClassLoader(Es2024Runtime.class.getClassLoader())
                .allowExperimentalOptions(true) // js.charset requires this in GraalJS 24.1.2.
                .option("js.charset", "UTF-8")
                .option("js.ecmascript-version", "2024")
                .option("js.esm-eval-returns-exports", "true")
                .option("js.unhandled-rejections", "throw")
                .option("engine.WarnInterpreterOnly", "false");
    }

    static Source source(String code) {
        // CNPC pages normally contain scripts. An explicit first-line marker enables modules.
        boolean module = code.stripLeading().lines().findFirst().orElse("").stripTrailing().equals("// @module");
        return Source.newBuilder("js", code, module ? "Script.mjs" : "Script.es2024.js")
                .uri(FMLPaths.GAMEDIR.get().resolve(module ? "Script.mjs" : "Script.es2024.js").toUri())
                .mimeType(module ? "application/javascript+module" : "application/javascript")
                .cached(false).buildLiteral();
    }
}
