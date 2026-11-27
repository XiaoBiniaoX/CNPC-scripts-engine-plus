package top.cnpcscripting.engine;

import top.cnpcplus.api.script.ApiText;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcplus.api.script.ScriptEditorApi;
import top.cnpcplus.api.script.ScriptLanguageApi;
import top.cnpcscripting.api.LanguageModule;
import top.cnpcscripting.groovy.GroovyLanguage;
import top.cnpcscripting.javaengine.JavaLanguage;
import top.cnpcscripting.python.PythonLanguage;
import top.cnpcscripting.lua.LuaLanguage;
import top.cnpcscripting.zergatul.ZergatulLanguage;
import top.cnpcscripting.es2024.Es2024Language;
import top.cnpcscripting.editor.LanguageCompletion;
import top.cnpcscripting.editor.LanguageHighlight;

import java.util.List;
import java.util.ArrayList;
import java.util.Set;

public final class Languages {
    private static final List<LanguageModule> MODULES = List.of(
            new PythonLanguage(), new JavaLanguage(), new GroovyLanguage(), new ZergatulLanguage(), new LuaLanguage(),
            new Es2024Language());

    private Languages() {}

    public static LanguageModule find(String name) {
        String engine = ScriptLanguageApi.engineName(name);
        return MODULES.stream().filter(module -> module.name().equalsIgnoreCase(engine)).findFirst().orElse(null);
    }

    public static void register() {
        for (LanguageModule module : MODULES) {
            String key = module.extension().substring(1), id = "cnpcscripting:" + key;
            ScriptLanguageApi.register(new ScriptLanguageApi.LanguageDescriptor(id, module.name(), Set.of(), module.extension(),
                            ApiText.literal(module.name()), ApiText.translatable("cnpcscripting.completion." + key)),
                    new LanguageEngine.Factory(module), engine -> ((LanguageEngine) engine).close());
            LanguageCompletion.register(module);
            ScriptEditorApi.register(id, new ScriptEditorApi.LanguageEditorProvider() {
                @Override public List<ScriptEditorApi.HighlightSpan> highlight(ScriptEditorApi.EditorSource source) {
                    return LanguageHighlight.highlight(source);
                }
                @Override public String hookTemplate(top.cnpcplus.api.script.ScriptMetadataApi.HookDescriptor hook) {
                    return module.template(hook);
                }
                @Override public ApiText completionHelp() { return ApiText.translatable("cnpcscripting.completion." + key); }
            });
            ScriptCheckApi.registerDetailed(id, Set.of(id), source -> {
                var findings = new ArrayList<ScriptCheckApi.Finding>();
                module.check(source, (severity, offset, length, translation, subject) ->
                        findings.add(new ScriptCheckApi.Finding(severity, offset, length, translation, subject)));
                var failure = findings.stream().filter(item -> item.translationKey().equals("cnpcscripting.check.failed")).findFirst();
                return new ScriptCheckApi.AnalysisResult(failure.isPresent() ? ScriptCheckApi.AnalysisState.INCOMPLETE
                        : ScriptCheckApi.AnalysisState.COMPLETE, findings, failure.map(item ->
                        ApiText.translatable(item.translationKey(), item.subject())).orElse(ApiText.literal("")));
            });
        }
    }

    public static void closeAll() { MODULES.forEach(LanguageModule::closeAll); }
}
