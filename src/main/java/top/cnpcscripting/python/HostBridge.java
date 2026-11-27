package top.cnpcscripting.python;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import org.apache.logging.log4j.Logger;

import java.lang.reflect.Array;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Consumer;

/** Only the event thread uses this table. Handles expire at the end of each event. */
final class HostBridge {
    @FunctionalInterface
    interface Callback { Object invoke(long id, String method, Object[] args, Class<?> result) throws Exception; }
    private final Callback callback;
    private final Map<Long, Object> objects = new LinkedHashMap<>();
    private final IdentityHashMap<Object, Long> ids = new IdentityHashMap<>();
    private long nextId;
    private static final Object INVALID = new Object();

    HostBridge(Callback callback) { this.callback = callback; }

    void clear() {
        objects.clear();
        ids.clear();
    }

    JsonElement encode(Object value) {
        if (value == null) return JsonNull.INSTANCE;
        if (value instanceof String text) return new JsonPrimitive(text);
        if (value instanceof Character character) return new JsonPrimitive(character);
        if (value instanceof Boolean bool) return new JsonPrimitive(bool);
        if (value instanceof Number number) return new JsonPrimitive(number);
        if (value instanceof Map<?, ?> map) {
            JsonObject result = new JsonObject();
            map.forEach((key, element) -> result.add(key.toString(), encode(element)));
            return result;
        }
        if (value instanceof Iterable<?> iterable) {
            JsonArray result = new JsonArray();
            iterable.forEach(element -> result.add(encode(element)));
            return result;
        }
        if (value.getClass().isArray()) {
            JsonArray result = new JsonArray();
            for (int i = 0; i < Array.getLength(value); i++) result.add(encode(Array.get(value, i)));
            return result;
        }
        return reference(value);
    }

    private JsonElement reference(Object value) {
        if (value == null || value instanceof String || value instanceof Character
                || value instanceof Boolean || value instanceof Number) return encode(value);
        long id = ids.computeIfAbsent(value, object -> {
            long allocated = ++nextId;
            objects.put(allocated, object);
            return allocated;
        });
        JsonObject result = new JsonObject();
        result.addProperty("$java", id);
        return result;
    }

    static boolean isApiType(Class<?> type) {
        if (type.getName().startsWith("noppes.npcs.api.")) return true;
        for (Class<?> contract : type.getInterfaces()) {
            if (isApiType(contract)) return true;
        }
        return type.getSuperclass() != null && isApiType(type.getSuperclass());
    }

    JsonElement dispatch(JsonObject request) throws ReflectiveOperationException {
        String operation = request.get("op").getAsString();
        String name = request.get("name").getAsString();
        if (operation.equals("package")) return new JsonPrimitive(isPackage(name));
        if (operation.equals("import")) {
            JsonObject result = new JsonObject();
            try { result.addProperty("$type", loadType(name).getTypeName()); }
            catch (ClassNotFoundException failure) {
                if (!isPackage(name)) throw failure;
                result.addProperty("$package", name);
            }
            return result;
        }
        if (operation.equals("type")) {
            JsonObject result = new JsonObject();
            result.addProperty("$type", loadType(name).getTypeName());
            return result;
        }
        if (operation.equals("to")) {
            return reference(convertResult(request.get("value"), loadType(name)));
        }
        boolean staticAccess = request.has("type");
        Class<?> imported = staticAccess ? loadType(request.get("type").getAsString()) : null;
        Object target = staticAccess ? imported : objects.get(request.get("target").getAsLong());
        if (target == null) throw new IllegalArgumentException("Java handle expired. Read objects from the current event; retain only data between events.");
        Class<?> type = staticAccess ? imported : target.getClass();
        if (operation.equals("from")) return encode(target);
        if (operation.equals("length")) return new JsonPrimitive(Array.getLength(target));
        if (operation.equals("index")) return reference(Array.get(target, request.get("index").getAsInt()));
        if (operation.equals("index_set")) {
            Array.set(target, request.get("index").getAsInt(), convertResult(request.get("value"), type.getComponentType()));
            return JsonNull.INSTANCE;
        }
        if (target instanceof Function<?, ?>) type = Function.class;
        if (target instanceof Consumer<?>) {
            type = Consumer.class;
            if (operation.equals("call") && name.equals("apply")) name = "accept";
        }
        if (target instanceof Logger) type = Logger.class;
        if (operation.equals("construct")) {
            JsonArray args = request.getAsJsonArray("args");
            if (type.isArray()) return reference(Array.newInstance(type.getComponentType(), args.get(0).getAsInt()));
            if (type.isInterface() && args.size() == 1) return reference(convertResult(args.get(0), type));
            Executable chosen = choose(type.getConstructors(), args);
            try {
                return reference(((java.lang.reflect.Constructor<?>) chosen).newInstance(arguments(chosen, args)));
            } catch (InvocationTargetException failure) {
                throw new IllegalArgumentException(failure.getCause().toString(), failure.getCause());
            }
        }
        if (operation.equals("get") || operation.equals("set")) {
            if (staticAccess && name.equals("class_")) return reference(type);
            if (!staticAccess && type.isArray() && name.equals("length")) return new JsonPrimitive(Array.getLength(target));
            Field field = null;
            try {
                field = type.getField(name);
            } catch (NoSuchFieldException ignored) {
                // CNPC events have public fields; other attributes are bound methods.
            }
            if (field != null) {
                if (staticAccess && !Modifier.isStatic(field.getModifiers())) throw new NoSuchFieldException(name + " is not static");
                if (operation.equals("get")) return reference(field.get(staticAccess ? null : target));
                field.set(staticAccess ? null : target, convertResult(request.get("value"), field.getType()));
                return JsonNull.INSTANCE;
            }
            if (operation.equals("set")) throw new NoSuchFieldException(name);
            for (Method method : type.getMethods()) {
                if (method.getName().equals(name) && (!staticAccess || Modifier.isStatic(method.getModifiers()))) {
                    JsonObject bound = new JsonObject();
                    bound.addProperty("$method", name);
                    if (staticAccess) bound.addProperty("$type", type.getTypeName());
                    else bound.addProperty("$target", request.get("target").getAsLong());
                    return bound;
                }
            }
            if (staticAccess) {
                for (Class<?> nested : type.getClasses()) if (nested.getSimpleName().equals(name)) {
                    JsonObject result = new JsonObject();
                    result.addProperty("$type", nested.getTypeName());
                    return result;
                }
            }
            throw new NoSuchFieldException(type.getName() + "." + name);
        }
        if (!operation.equals("call")) throw new IllegalArgumentException("Unknown bridge operation " + operation);
        JsonArray arguments = request.getAsJsonArray("args");
        String member = name;
        boolean onlyStatic = staticAccess;
        Method chosen = (Method) choose(java.util.Arrays.stream(type.getMethods())
                .filter(method -> method.getName().equals(member) && !method.isBridge()
                        && (!onlyStatic || Modifier.isStatic(method.getModifiers()))).toArray(Method[]::new), arguments);
        if (!Modifier.isPublic(chosen.getDeclaringClass().getModifiers())) {
            // Some wrapper implementations are package private; invoke their public interface.
            chosen = publicDeclaration(type, chosen);
        }
        try {
            Object result = chosen.invoke(staticAccess ? null : target, arguments(chosen, arguments));
            return isApiType(type) || type.getName().startsWith("bin.cnpcplus.script.tools.") ? encode(result) : reference(result);
        } catch (InvocationTargetException exception) {
            throw new IllegalArgumentException(exception.getCause().toString(), exception.getCause());
        }
    }

    static Class<?> loadType(String name) throws ClassNotFoundException {
        if (name.endsWith("[]")) return Array.newInstance(loadType(name.substring(0, name.length() - 2)), 0).getClass();
        Class<?> primitive = switch (name) {
            case "boolean" -> boolean.class; case "byte" -> byte.class; case "short" -> short.class;
            case "int" -> int.class; case "long" -> long.class; case "float" -> float.class;
            case "double" -> double.class; case "char" -> char.class; case "void" -> void.class;
            default -> null;
        };
        if (primitive != null) return primitive;
        try { return Class.forName(name, false, HostBridge.class.getClassLoader()); }
        catch (ClassNotFoundException original) {
            int dot = name.lastIndexOf('.');
            if (dot < 0) throw original;
            return loadType(name.substring(0, dot) + "$" + name.substring(dot + 1));
        }
    }

    static boolean isPackage(String name) {
        return java.util.Arrays.stream(Package.getPackages()).anyMatch(pack -> pack.getName().equals(name)
                || pack.getName().startsWith(name + "."))
                || HostBridge.class.getClassLoader().getResource(name.replace('.', '/') + "/") != null;
    }

    private Executable choose(Executable[] choices, JsonArray args) throws NoSuchMethodException {
        Executable chosen = null;
        int best = Integer.MAX_VALUE;
        java.util.Arrays.sort(choices, java.util.Comparator.comparing(Executable::toString));
        for (Executable candidate : choices) {
            Object[] converted = arguments(candidate, args);
            if (converted == null) continue;
            int score = candidate.isVarArgs() ? 20 : 0;
            Class<?>[] types = candidate.getParameterTypes();
            for (int i = 0; i < types.length; i++) {
                Class<?> type = types[i];
                if (type == Object.class) score += 10;
                if (type == long.class || type == Long.class) score++;
                if (type == double.class || type == Double.class) score += 3;
                if (type == float.class || type == Float.class) score += 4;
            }
            if (score < best) { best = score; chosen = candidate; }
        }
        if (chosen == null) throw new NoSuchMethodException("No compatible public overload for " + args);
        return chosen;
    }

    private Object[] arguments(Executable method, JsonArray args) {
        Class<?>[] types = method.getParameterTypes();
        if (args.size() == types.length) {
            Object[] fixed = new Object[types.length];
            boolean valid = true;
            for (int i = 0; i < types.length; i++) {
                fixed[i] = convert(args.get(i), types[i]);
                if (fixed[i] == INVALID) { valid = false; break; }
            }
            if (valid) return fixed;
        }
        if (!method.isVarArgs() || args.size() < types.length - 1) return null;
        Object[] result = new Object[types.length];
        for (int i = 0; i < types.length - 1; i++) {
            result[i] = convert(args.get(i), types[i]);
            if (result[i] == INVALID) return null;
        }
        Class<?> component = types[types.length - 1].getComponentType();
        Object tail = Array.newInstance(component, args.size() - types.length + 1);
        for (int i = types.length - 1; i < args.size(); i++) {
            Object value = convert(args.get(i), component);
            if (value == INVALID) return null;
            Array.set(tail, i - types.length + 1, value);
        }
        result[result.length - 1] = tail;
        return result;
    }

    Object convertResult(JsonElement value, Class<?> type) {
        Object result = convert(value, type);
        if (result == INVALID) throw new IllegalArgumentException("Cannot convert " + value + " to " + type.getTypeName());
        return result;
    }

    private static Method publicDeclaration(Class<?> type, Method method) throws NoSuchMethodException {
        for (Class<?> contract : type.getInterfaces()) {
            try {
                return contract.getMethod(method.getName(), method.getParameterTypes());
            } catch (NoSuchMethodException ignored) {
                // Try the next actual interface.
            }
        }
        if (type.getSuperclass() != null) return publicDeclaration(type.getSuperclass(), method);
        throw new NoSuchMethodException(method.toString());
    }

    private Object convert(JsonElement value, Class<?> type) {
        if (value == null || value.isJsonNull()) return type.isPrimitive() ? INVALID : null;
        if (value.isJsonObject() && value.getAsJsonObject().has("$type")) {
            try {
                Class<?> imported = loadType(value.getAsJsonObject().get("$type").getAsString());
                return type.isAssignableFrom(Class.class) ? imported : INVALID;
            } catch (ClassNotFoundException failure) { return INVALID; }
        }
        if (value.isJsonObject() && value.getAsJsonObject().has("$callback")) {
            if (!type.isInterface()) return INVALID;
            long id = value.getAsJsonObject().get("$callback").getAsLong();
            return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) return switch (method.getName()) {
                    case "toString" -> "Python callback " + id;
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    default -> null;
                };
                return callback.invoke(id, method.getName(), args, method.getReturnType());
            });
        }
        if (value.isJsonObject() && value.getAsJsonObject().has("$java")) {
            Object object = objects.get(value.getAsJsonObject().get("$java").getAsLong());
            return object != null && type.isInstance(object) ? object : INVALID;
        }
        if (value.isJsonArray()) {
            JsonArray values = value.getAsJsonArray();
            if (type.isArray()) {
                Object array = Array.newInstance(type.getComponentType(), values.size());
                for (int i = 0; i < values.size(); i++) {
                    Object element = convert(values.get(i), type.getComponentType());
                    if (element == INVALID) return INVALID;
                    Array.set(array, i, element);
                }
                return array;
            }
            if (type != Object.class && !type.isAssignableFrom(ArrayList.class)) return INVALID;
            List<Object> result = new ArrayList<>();
            for (JsonElement element : values) result.add(convert(element, Object.class));
            return result;
        }
        if (value.isJsonObject()) {
            if (type != Object.class && !type.isAssignableFrom(LinkedHashMap.class)) return INVALID;
            Map<String, Object> result = new LinkedHashMap<>();
            value.getAsJsonObject().entrySet().forEach(entry -> result.put(entry.getKey(), convert(entry.getValue(), Object.class)));
            return result;
        }
        JsonPrimitive primitive = value.getAsJsonPrimitive();
        if (primitive.isBoolean()) return type == Object.class || type == boolean.class || type == Boolean.class ? primitive.getAsBoolean() : INVALID;
        if (primitive.isString()) {
            if (type.isEnum()) {
                for (Object constant : type.getEnumConstants()) if (((Enum<?>) constant).name().equals(primitive.getAsString())) return constant;
                return INVALID;
            }
            if (type == char.class || type == Character.class) return primitive.getAsString().length() == 1 ? primitive.getAsString().charAt(0) : INVALID;
            return type.isAssignableFrom(String.class) ? primitive.getAsString() : INVALID;
        }
        if (!primitive.isNumber()) return INVALID;
        double number = primitive.getAsDouble();
        if (!Double.isFinite(number)) return INVALID;
        if (type == double.class || type == Double.class) return number;
        if (type == float.class || type == Float.class) return Math.abs(number) <= Float.MAX_VALUE ? (float) number : INVALID;
        if (type == Object.class || type == Number.class) {
            if (primitive.getAsString().matches("-?\\d+")) {
                try { return primitive.getAsBigDecimal().longValueExact(); }
                catch (ArithmeticException exception) { return INVALID; }
            }
            return number;
        }
        if (number != Math.rint(number)) return INVALID;
        if (type == int.class || type == Integer.class) return number >= Integer.MIN_VALUE && number <= Integer.MAX_VALUE ? (int) number : INVALID;
        if (type == long.class || type == Long.class) {
            try { return primitive.getAsBigDecimal().longValueExact(); }
            catch (ArithmeticException exception) { return INVALID; }
        }
        if (type == short.class || type == Short.class) return number >= Short.MIN_VALUE && number <= Short.MAX_VALUE ? (short) number : INVALID;
        if (type == byte.class || type == Byte.class) return number >= Byte.MIN_VALUE && number <= Byte.MAX_VALUE ? (byte) number : INVALID;
        return INVALID;
    }
}
