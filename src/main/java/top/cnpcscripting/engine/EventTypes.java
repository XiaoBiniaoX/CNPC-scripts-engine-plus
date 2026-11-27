package top.cnpcscripting.engine;

import top.cnpcplus.api.script.ScriptPageApi;

import java.util.List;

/** Event type metadata shared by the two statically typed language templates. */
public final class EventTypes {
    private EventTypes() {}

    public static String name(String hook, String eventContext) {
        return descriptor(hook, eventContext).sourceTypeName().orElse("java.lang.Object");
    }

    public static String binaryName(String hook, String eventContext) {
        return descriptor(hook, eventContext).binaryTypeName().orElse("java.lang.Object");
    }

    private static ScriptPageApi.HookDescriptor descriptor(String hook, String eventContext) {
        return ScriptPageApi.hooks(List.of(hook), carrier(eventContext)).get(0);
    }

    public static ScriptPageApi.Carrier carrier(String context) {
        return switch (context) {
            case "NpcEvent" -> ScriptPageApi.Carrier.NPC;
            case "PlayerEvent" -> ScriptPageApi.Carrier.PLAYER;
            case "BlockEvent" -> ScriptPageApi.Carrier.BLOCK;
            case "BlockDoorEvent" -> ScriptPageApi.Carrier.BLOCK_DOOR;
            case "ItemEvent" -> ScriptPageApi.Carrier.ITEM;
            case "ForgeEvent" -> ScriptPageApi.Carrier.FORGE;
            default -> ScriptPageApi.Carrier.UNKNOWN;
        };
    }

    public static String context(ScriptPageApi.Carrier carrier) {
        return switch (carrier) {
            case NPC -> "NpcEvent";
            case PLAYER -> "PlayerEvent";
            case BLOCK -> "BlockEvent";
            case BLOCK_DOOR -> "BlockDoorEvent";
            case ITEM -> "ItemEvent";
            case FORGE -> "ForgeEvent";
            case UNKNOWN -> "";
        };
    }
}
