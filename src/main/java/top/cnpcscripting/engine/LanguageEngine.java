package top.cnpcscripting.engine;

import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcplus.api.script.ApiText;
import top.cnpcplus.api.script.ScriptDiagnosticApi;
import top.cnpcplus.api.script.ScriptPageApi;
import top.cnpcplus.api.script.ScriptScopeApi;
import javax.script.*;
import java.io.IOException;
import java.io.Reader;
import java.util.HashMap;
import java.util.List;
import java.util.regex.Pattern;

/** Uses CNPC's native globals, console, ScriptScope and error/synchronization chain. */
public final class LanguageEngine extends AbstractScriptEngine implements Invocable, AutoCloseable {
    private static final Pattern ERROR_LINE = Pattern.compile(
            "(?:Script(?:\\.(?:groovy|lua|zs|es2024\\.js|mjs))?(?:\"\\])?"
                    + "|top\\.cnpcscripting\\.generated\\.Page[^\\r\\n]*\\(Page\\.java):\\s*(\\d+)"
                    + "|File \"<cnpc-python315>\", line (\\d+)"
                    + "|(?:at line number|@ line)\\s+(\\d+)");
    private final Factory factory;
    private final ScriptExecutor executor;

    private LanguageEngine(Factory factory) {
        this.factory = factory;
        executor = factory.module.createExecutor();
    }

    @Override public Object eval(String source, ScriptContext context) {
        executor.initialize(factory.module.name(), new HashMap<>(context.getBindings(ScriptContext.ENGINE_SCOPE)));
        executor.setScript(source);
        return null;
    }

    @Override public Object eval(Reader reader, ScriptContext context) throws ScriptException {
        StringBuilder source = new StringBuilder();
        char[] buffer = new char[4096];
        try {
            int count;
            while ((count = reader.read(buffer)) != -1) source.append(buffer, 0, count);
        } catch (IOException failure) { throw new ScriptException(failure); }
        return eval(source.toString(), context);
    }

    @Override public Object invokeFunction(String name, Object... arguments) throws ScriptException, NoSuchMethodException {
        var scope = ScriptScopeApi.currentContext();
        var source = scope.map(value -> ScriptPageApi.snapshot(value.page()));
        String output = executor.run(name, arguments.length == 0 ? null : arguments[0]);
        if (executor.isErrored()) {
            // Only our emitted source names can identify a generated-source line.
            var location = ERROR_LINE.matcher(output);
            int line = -1;
            if (location.find()) {
                String number = location.group(1) != null ? location.group(1)
                        : location.group(2) != null ? location.group(2) : location.group(3);
                line = Integer.parseInt(number);
            }
            if (scope.isPresent() && source.isPresent()) {
                String main = source.get().mainText(), sourceId = "main";
                int offset = line > 0 ? 0 : -1, length = 0;
                for (int row = 1; row < line && offset >= 0; row++) {
                    int newline = main.indexOf('\n', offset);
                    offset = newline < 0 ? -1 : newline + 1;
                }
                if (line > 0 && (offset < 0 || offset >= main.length())) {
                    if (scope.get().page().scripts.isEmpty()) offset = main.length();
                    else { sourceId = "linked"; offset = -1; }
                } else if (offset >= 0) {
                    int end = main.indexOf('\n', offset);
                    length = (end < 0 ? main.length() : end) - offset;
                }
                ScriptDiagnosticApi.reportRuntimeError(scope.get().page(), source.get(),
                        new ScriptDiagnosticApi.RuntimeDiagnostic(sourceId, offset, length,
                                ApiText.literal(output.substring(0, Math.min(512, output.length())))));
            }
            if (line > 0) throw new ScriptException(output, "Script", line);
            throw new ScriptException(output);
        }
        try { context.getWriter().write(output); context.getWriter().flush(); }
        catch (IOException failure) { throw new ScriptException(failure); }
        if (executor.isUnknownFunction(name)) throw new NoSuchMethodException(name);
        return null;
    }

    @Override public Object invokeMethod(Object object, String name, Object... arguments) throws NoSuchMethodException {
        throw new NoSuchMethodException(name);
    }
    @Override public <T> T getInterface(Class<T> type) { return null; }
    @Override public <T> T getInterface(Object object, Class<T> type) { return null; }
    @Override public Bindings createBindings() { return new SimpleBindings(); }
    @Override public ScriptEngineFactory getFactory() { return factory; }
    @Override public void close() { executor.close(); }

    public record Factory(LanguageModule module) implements ScriptEngineFactory {
        @Override public String getEngineName() { return "CNPC Scripts Engine Plus: " + module.name(); }
        @Override public String getEngineVersion() { return "1.0.0"; }
        @Override public List<String> getExtensions() { return List.of(module.extension().substring(1)); }
        @Override public List<String> getMimeTypes() { return List.of(); }
        @Override public List<String> getNames() { return List.of(module.name()); }
        @Override public String getLanguageName() { return module.name(); }
        @Override public String getLanguageVersion() { return module.name(); }
        @Override public Object getParameter(String key) {
            return switch (key) {
                case ScriptEngine.NAME, ScriptEngine.LANGUAGE -> module.name();
                case ScriptEngine.ENGINE -> getEngineName();
                case ScriptEngine.ENGINE_VERSION -> getEngineVersion();
                case ScriptEngine.LANGUAGE_VERSION -> getLanguageVersion();
                default -> null;
            };
        }
        @Override public String getMethodCallSyntax(String object, String method, String... arguments) { throw new UnsupportedOperationException(); }
        @Override public String getOutputStatement(String value) { throw new UnsupportedOperationException(); }
        @Override public String getProgram(String... statements) { return String.join("\n", statements); }
        @Override public ScriptEngine getScriptEngine() { return new LanguageEngine(this); }
    }
}
