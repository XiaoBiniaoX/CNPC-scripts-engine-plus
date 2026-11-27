package top.cnpcscripting.api;

import top.cnpcscripting.api.ScriptExecutor;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor;

/** One implementation per language. Common code does not interpret language syntax. */
public interface LanguageModule {
    String name();
    String extension();
    ScriptExecutor createExecutor();
    String template(HookDescriptor hook);
    void check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter);
    default void closeAll() {}
}
