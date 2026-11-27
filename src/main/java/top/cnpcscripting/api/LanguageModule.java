package top.cnpcscripting.api;

import noppes.npcs.controllers.IScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;

/** One implementation per language. Common code does not interpret language syntax. */
public interface LanguageModule {
    String name();
    String extension();
    IScriptExecutor createExecutor();
    String template(String hook, String eventContext);
    void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter);
    default ScriptCheckApi.CheckState checkStatus(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        check(source, reporter);
        return ScriptCheckApi.CheckState.CHECKED;
    }
    default void closeAll() {}
}
