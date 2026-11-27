package top.cnpcscripting.api;

import java.util.Map;

/** Language execution boundary; the 1.21.1 CNPC host is connected through JSR-223. */
public interface ScriptExecutor extends AutoCloseable {
    void initialize(String language, Map<String, Object> globals);
    void setScript(String code);
    String run(String hook, Object event);
    boolean isErrored();
    boolean isInit();
    boolean isUnknownFunction(String name);
    @Override void close();
}
