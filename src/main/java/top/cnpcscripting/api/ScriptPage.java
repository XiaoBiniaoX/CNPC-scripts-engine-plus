package top.cnpcscripting.api;

/** Implemented on each native ScriptContainer; an empty override inherits the handler language. */
public interface ScriptPage {
    String cnpcscripting$language();
    void cnpcscripting$language(String language);
    String cnpcscripting$effectiveLanguage();
}
