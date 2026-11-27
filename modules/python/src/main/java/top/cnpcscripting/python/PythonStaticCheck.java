package top.cnpcscripting.python;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import noppes.npcs.controllers.ScriptContainer;
import top.cnpcplus.api.script.ScriptCheckApi;
import top.cnpcplus.api.script.ScriptMetadataApi;

import java.io.IOException;
import java.lang.reflect.Executable;
import java.lang.reflect.Modifier;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Metadata + CPython AST/compile only. Never invokes or imports user script code. */
public final class PythonStaticCheck {
    private PythonStaticCheck() {}

    static ScriptCheckApi.CheckState check(ScriptCheckApi.Source source, ScriptCheckApi.Reporter reporter) {
        try (PythonProcess process = new PythonProcess("/python/cnpc_check.py")) {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(15);
            JsonObject request = new JsonObject();
            request.addProperty("text", source.text());
            JsonArray globals = new JsonArray();
            source.globals().forEach(globals::add);
            request.add("globals", globals);
            JsonObject roots = new JsonObject();
            ScriptContainer.Data.forEach((name, value) -> {
                if (value != null) roots.addProperty(name, "J:" + value.getClass().getName());
            });
            ScriptMetadataApi.globals().forEach(global -> roots.addProperty(global.name(), "J:" + global.typeName()));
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
                        throw new IOException("Self-check requires CPython 3.15");
                    for (var item : message.getAsJsonArray("findings")) {
                        JsonObject finding = item.getAsJsonObject();
                        reporter.report(ScriptCheckApi.Severity.valueOf(finding.get("severity").getAsString()),
                                finding.get("offset").getAsInt(), finding.get("length").getAsInt(),
                                "cnpcscripting.check.finding", finding.get("code").getAsString() + ": " + finding.get("message").getAsString());
                    }
                    return ScriptCheckApi.CheckState.CHECKED;
                } else throw new IOException("Unexpected checker response: " + message);
            }
        } catch (IOException | RuntimeException failure) {
            reporter.report(ScriptCheckApi.Severity.WARN, 0, Math.min(1, source.text().length()),
                    "cnpcscripting.check.failed", failure.getMessage());
        } catch (InterruptedException failure) {
            Thread.currentThread().interrupt();
            reporter.report(ScriptCheckApi.Severity.WARN, 0, 0, "cnpcscripting.check.failed", "Interrupted");
        }
        return ScriptCheckApi.CheckState.FAILED;
    }

    static JsonObject describe(String name) {
        JsonObject result = new JsonObject();
        try {
            Class<?> type = HostBridge.loadType(name);
            result.addProperty("name", type.getName());
            JsonObject fields = new JsonObject();
            for (var field : type.getFields()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("type", field.getType().getTypeName());
                entry.addProperty("static", Modifier.isStatic(field.getModifiers()));
                fields.add(field.getName(), entry);
            }
            result.add("fields", fields);
            JsonObject methods = new JsonObject();
            for (var method : type.getMethods()) {
                if (method.isBridge() || method.isSynthetic()) continue;
                if (!methods.has(method.getName())) methods.add(method.getName(), new JsonArray());
                JsonObject entry = signature(method);
                entry.addProperty("type", method.getReturnType().getTypeName());
                if (HostBridge.isApiType(type) || type.getName().startsWith("top.cnpcplus.script.tools.")) {
                    Class<?> returned = method.getReturnType();
                    if (Map.class.isAssignableFrom(returned)) entry.addProperty("python", "dict");
                    else if (returned.isArray() || Iterable.class.isAssignableFrom(returned)) entry.addProperty("python", "list");
                }
                entry.addProperty("static", Modifier.isStatic(method.getModifiers()));
                entry.addProperty("deprecated", method.isAnnotationPresent(Deprecated.class));
                methods.getAsJsonArray(method.getName()).add(entry);
            }
            result.add("methods", methods);
            JsonArray constructors = new JsonArray();
            for (var constructor : type.getConstructors()) constructors.add(signature(constructor));
            result.add("constructors", constructors);
            JsonObject nested = new JsonObject();
            for (Class<?> child : type.getClasses()) nested.addProperty(child.getSimpleName(), child.getName());
            result.add("nested", nested);
        } catch (ClassNotFoundException | LinkageError failure) {
            result.addProperty("package", HostBridge.isPackage(name));
        }
        return result;
    }

    private static JsonObject signature(Executable executable) {
        JsonObject result = new JsonObject();
        JsonArray parameters = new JsonArray();
        for (Class<?> type : executable.getParameterTypes()) parameters.add(type.getTypeName());
        result.add("params", parameters);
        result.addProperty("varargs", executable.isVarArgs());
        return result;
    }
}
