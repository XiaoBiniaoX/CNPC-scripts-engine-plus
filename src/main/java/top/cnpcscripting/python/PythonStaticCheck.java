package top.cnpcscripting.python;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import bin.cnpcplus.api.script.ScriptCheckApi;
import bin.cnpcplus.api.script.ScriptMetadataApi;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Metadata + CPython AST/compile only. Never invokes or imports user script code. */
public final class PythonStaticCheck {
    private PythonStaticCheck() {}

    static ScriptCheckApi.Status check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        PythonProcess started;
        try { started = new PythonProcess("/python/cnpc_check.py"); }
        catch (IOException missing) {
            reporter.report(ScriptCheckApi.Severity.WARN, -1, 0, "cnpcscripting.check.failed", missing.getMessage());
            return ScriptCheckApi.Status.DEPENDENCY_MISSING;
        }
        try (PythonProcess process = started) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            JsonObject request = new JsonObject();
            request.addProperty("text", source.text());
            JsonArray globals = new JsonArray();
            source.globals().forEach(globals::add);
            request.add("globals", globals);
            JsonObject roots = new JsonObject();
            var context = new ScriptMetadataApi.MetadataContext("UNKNOWN", source.language(), source.globals());
            for (var global : ScriptMetadataApi.globals(context))
                if (!global.invocationOnly() && !ScriptMetadataApi.UNKNOWN.equals(global.typeName()))
                    roots.addProperty(global.name(), "J:" + (global.name().equals("log")
                            ? "java.util.function.Function" : global.typeName()));
            request.add("roots", roots);
            JsonArray events = new JsonArray();
            for (String outer : new String[]{"NpcEvent", "PlayerEvent", "BlockEvent", "ItemEvent", "ProjectileEvent",
                    "WorldEvent", "CustomGuiEvent", "DialogEvent", "RoleEvent", "QuestEvent", "ContainerEvent"}) {
                try {
                    Class<?> type = HostBridge.loadType("noppes.npcs.api.event." + outer);
                    events.add(type.getName());
                    for (Class<?> nested : type.getClasses()) events.add(nested.getName());
                } catch (ClassNotFoundException ignored) { /* Not present in every CNPC port. */ }
            }
            request.add("events", events);
            process.send(request);
            Map<String, JsonObject> metadata = new HashMap<>();
            while (true) {
                JsonObject message = process.receive(deadline);
                String kind = message.get("kind").getAsString();
                if (kind.equals("describe")) {
                    String name = message.get("name").getAsString();
                    process.send(metadata.computeIfAbsent(name, PythonStaticCheck::describe));
                } else if (kind.equals("result")) {
                    if (!message.get("version").getAsString().startsWith("3.15."))
                        return ScriptCheckApi.Status.DEPENDENCY_MISSING;
                    for (var item : message.getAsJsonArray("findings")) {
                        JsonObject finding = item.getAsJsonObject();
                        reporter.report(ScriptCheckApi.Severity.valueOf(finding.get("severity").getAsString()),
                                finding.get("offset").getAsInt(), finding.get("length").getAsInt(),
                                "cnpcscripting.check.finding", finding.get("code").getAsString() + ": " + finding.get("message").getAsString());
                    }
                    return ScriptCheckApi.Status.SUCCESS;
                } else throw new IOException("Unexpected checker response: " + message);
            }
        } catch (IOException | RuntimeException failure) {
            reporter.report(ScriptCheckApi.Severity.WARN, 0, Math.min(1, source.text().length()),
                    "cnpcscripting.check.failed", failure.getMessage());
            return failure instanceof PythonProcess.Timeout ? ScriptCheckApi.Status.TIMED_OUT : ScriptCheckApi.Status.FAILED;
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            reporter.report(ScriptCheckApi.Severity.WARN, 0, 0, "cnpcscripting.check.failed", "Interrupted");
            return ScriptCheckApi.Status.FAILED;
        }
    }

    static JsonObject describe(String name) {
        JsonObject result = new JsonObject();
        try {
            Class<?> type = HostBridge.loadType(name);
            var metadata = ScriptMetadataApi.describeType(type.getName());
            if (!metadata.status().equals("SUCCESS")) {
                result.addProperty("package", HostBridge.isPackage(name));
                return result;
            }
            result.addProperty("name", type.getName());
            JsonObject fields = new JsonObject();
            JsonObject methods = new JsonObject();
            for (var member : metadata.members()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("type", ScriptMetadataApi.UNKNOWN.equals(member.typeName())
                        ? erasedType(member.genericSignature()) : member.typeName());
                entry.addProperty("static", member.staticMember());
                if (member.kind().equals("FIELD")) { fields.add(member.name(), entry); continue; }
                if (!methods.has(member.name())) methods.add(member.name(), new JsonArray());
                signature(entry, member);
                if (HostBridge.isApiType(type) || type.getName().startsWith("bin.cnpcplus.script.tools.")) {
                    String returned = member.genericSignature();
                    if (returned.startsWith("java.util.Map")) entry.addProperty("python", "dict");
                    else if (returned.endsWith("[]") || returned.startsWith("java.util.List")
                            || returned.startsWith("java.util.Set") || returned.startsWith("java.util.Collection")
                            || returned.startsWith("java.lang.Iterable")) entry.addProperty("python", "list");
                }
                entry.addProperty("deprecated", member.deprecated());
                methods.getAsJsonArray(member.name()).add(entry);
            }
            result.add("fields", fields);
            result.add("methods", methods);
            JsonArray constructors = new JsonArray();
            for (var constructor : metadata.constructors()) {
                JsonObject entry = new JsonObject(); signature(entry, constructor); constructors.add(entry);
            }
            result.add("constructors", constructors);
            JsonObject nested = new JsonObject();
            for (String child : metadata.nestedTypes()) nested.addProperty(child.substring(child.lastIndexOf('$') + 1), child);
            result.add("nested", nested);
        } catch (ClassNotFoundException | LinkageError failure) {
            result.addProperty("package", HostBridge.isPackage(name));
        }
        return result;
    }

    private static void signature(JsonObject result, ScriptMetadataApi.MemberInfo member) {
        JsonArray parameters = new JsonArray();
        for (var parameter : member.parameters()) parameters.add(ScriptMetadataApi.UNKNOWN.equals(parameter.typeName())
                ? erasedType(parameter.genericSignature()) : parameter.typeName());
        result.add("params", parameters);
        result.addProperty("varargs", member.varargs());
    }

    private static String erasedType(String signature) {
        String erased = signature.replaceAll("<.*>", "");
        return erased.contains(".") && !erased.startsWith("?") ? erased : "java.lang.Object";
    }
}
