package top.cnpcscripting.javaengine;

import java.io.PrintWriter;
import java.util.function.Function;

/** Parent of generated binding/page classes. Java keeps normal Java member access rules. */
public class JavaScriptBase {
    public PrintWriter out;
    public Function<Object, Void> log;
    public Function<Object, String> dump;
    public void print(Object value) { out.print(value); }
    public void println(Object value) { out.println(value); }
}
