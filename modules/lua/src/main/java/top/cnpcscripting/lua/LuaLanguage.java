package top.cnpcscripting.lua;

import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcscripting.internal.luaj.vm2.LuaError;
import top.cnpcscripting.internal.luaj.vm2.compiler.LuaC;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcscripting.api.LanguageModule;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

public final class LuaLanguage implements LanguageModule {
    public static final String NAME = "Lua 5.2 (LuaJ)";
    @Override public String name() { return NAME; }
    @Override public String extension() { return ".lua"; }
    @Override public ScriptExecutor createExecutor() { return new LuaExecutor(); }
    @Override public String template(top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor hook) { return "function " + hook.name() + "(event)\nend\n"; }

    @Override public void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        // Only compile a prototype. No environment, standard libraries or user chunk is evaluated.
        try {
            LuaC.instance.compile(new ByteArrayInputStream(source.text().getBytes(StandardCharsets.UTF_8)), "Script.lua");
        } catch (LuaError failure) {
            var match = Pattern.compile(":(\\d+):").matcher(failure.getMessage());
            int line = match.find() ? Integer.parseInt(match.group(1)) : 1;
            int offset = 0;
            for (int row = 1; row < line && offset < source.text().length(); row++) {
                int newline = source.text().indexOf('\n', offset);
                offset = newline < 0 ? source.text().length() : newline + 1;
            }
            reporter.report(ScriptCheckApi.Severity.ERROR, offset, 1,
                    "cnpcscripting.check.finding", "Lua: " + failure.getMessage());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not read in-memory Lua source", failure);
        }
    }
}
