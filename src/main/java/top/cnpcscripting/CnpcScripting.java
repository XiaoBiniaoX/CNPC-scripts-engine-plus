package top.cnpcscripting;

import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import top.cnpcscripting.engine.Languages;
import top.cnpcscripting.python.PythonLanguage;

@Mod(CnpcScripting.MOD_ID)
public final class CnpcScripting {
    public static final String MOD_ID = "cnpcscripting";
    public static final String LANGUAGE = PythonLanguage.NAME;
    public static final ModConfigSpec.ConfigValue<String> PYTHON;
    public static final ModConfigSpec.IntValue TIMEOUT_MS;
    public static final ModConfigSpec CONFIG;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        PYTHON = builder.comment("CPython 3.15 executable path, or auto. No downloads are performed.")
                .define("pythonExecutable", "auto");
        TIMEOUT_MS = builder.comment("Maximum duration of a Python event, including API round trips.")
                .defineInRange("eventTimeoutMillis", 2000, 100, 30000);
        CONFIG = builder.build();
    }

    public CnpcScripting(ModContainer container) {
        container.registerConfig(ModConfig.Type.COMMON, CONFIG);
        Languages.register();
    }
}
