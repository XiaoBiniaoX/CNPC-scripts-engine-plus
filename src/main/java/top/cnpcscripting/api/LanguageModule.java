package top.cnpcscripting.api;

import bin.cnpcplus.api.script.PageContext;
import bin.cnpcplus.api.script.ScriptRuntime;
import bin.cnpcplus.api.script.ScriptCheckApi;

/** One implementation per language. Common code does not interpret language syntax. */
public interface LanguageModule {
    String name();
    String extension();
    default String id() { return "cnpcscripting:" + extension().substring(1); }
    ScriptRuntime createRuntime(PageContext context);
    String template(String hook, String eventContext);
    ScriptCheckApi.Status check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter);
}
