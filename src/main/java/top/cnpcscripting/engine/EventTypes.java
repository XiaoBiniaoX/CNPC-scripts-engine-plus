package top.cnpcscripting.engine;

import bin.cnpcplus.api.script.ScriptMetadataApi;
import java.util.Collections;

/** Event types come from the host's verified metadata; unknown hooks use Object. */
public final class EventTypes {
    private EventTypes() {}
    public static String name(String hook, String context) {
        for (var info : ScriptMetadataApi.hooks(new ScriptMetadataApi.MetadataContext(context, "", Collections.emptySet())))
            if (info.hookName().equals(hook) && info.eventTypeKnown()) return info.eventTypeName().replace('$', '.');
        return "java.lang.Object";
    }
}
