package top.cnpcscripting.es2021;

import org.graalvm.polyglot.Context;
import org.graalvm.polyglot.Source;
import com.oracle.js.parser.ErrorManager;
import com.oracle.js.parser.JSErrorType;
import com.oracle.js.parser.Parser;
import com.oracle.js.parser.ParserException;
import com.oracle.js.parser.ScriptEnvironment;
import com.oracle.js.parser.TokenType;
import com.oracle.js.parser.ir.ForNode;
import com.oracle.js.parser.ir.FunctionNode;
import com.oracle.js.parser.ir.LexicalContext;
import com.oracle.js.parser.ir.Node;
import com.oracle.js.parser.ir.UnaryNode;
import com.oracle.js.parser.ir.visitor.NodeVisitor;

/** Execution and parse-only checking use the same ECMAScript version/source kind. */
final class Es2021Runtime {
    private Es2021Runtime() {}

    static Context.Builder builder() {
        return Context.newBuilder("js")
                .hostClassLoader(Es2021Runtime.class.getClassLoader())
                .allowExperimentalOptions(true)
                .option("js.ecmascript-version", "2021")
                .option("js.class-fields", "false")
                .option("js.top-level-await", "false")
                .option("js.unhandled-rejections", "throw")
                .option("engine.WarnInterpreterOnly", "false");
    }

    static Source source(String code) {
        // CNPC pages normally contain scripts. An explicit first-line marker enables modules.
        boolean module = code.trim().split("\\R", 2)[0].trim().equals("// @module");
        return Source.newBuilder("js", code, module ? "Script.mjs" : "Script.es2021.js")
                .uri(new java.io.File(module ? "Script.mjs" : "Script.es2021.js").toURI())
                .mimeType(module ? "application/javascript+module" : "application/javascript")
                .cached(false).buildLiteral();
    }

    static void checkModule(String name, String code) {
        // In 21.2 Context.parse(module) defers parsing, and its top-level-await option is ineffective.
        com.oracle.js.parser.Source source = com.oracle.js.parser.Source.sourceFor(name, code);
        Parser parser = new Parser(ScriptEnvironment.builder().ecmaScriptVersion(12)
                .classFields(false).allowBigInt(true).annexB(true).shebang(true).build(),
                source, new ErrorManager.ThrowErrorManager());
        FunctionNode module = parser.parseModule(name);
        module.accept(new NodeVisitor<LexicalContext>(new LexicalContext()) {
            @Override public boolean enterFunctionNode(FunctionNode node) { return node == module; }
            @Override public boolean enterUnaryNode(UnaryNode node) {
                if (node.isTokenType(TokenType.AWAIT)) reject(node);
                return true;
            }
            @Override public boolean enterForNode(ForNode node) {
                if (node.isForAwaitOf()) reject(node);
                return true;
            }
            private void reject(Node node) {
                throw new ParserException(JSErrorType.SyntaxError, "Top-level await requires ES2022",
                        source, source.getLine(node.getStart()), source.getColumn(node.getStart()), node.getToken());
            }
        });
    }
}
