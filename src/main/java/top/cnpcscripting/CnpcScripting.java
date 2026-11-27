package top.cnpcscripting;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import top.cnpcscripting.engine.Languages;
import top.cnpcscripting.engine.JvmExecutor;
import top.cnpcscripting.python.PythonLanguage;
import top.cnpcplus.api.script.CnpcPlusApi;

import java.util.Set;

@Mod(CnpcScripting.MOD_ID)
public final class CnpcScripting {
    public static final String MOD_ID = "cnpcscripting";
    public static final String LANGUAGE = PythonLanguage.NAME;
    public static final ForgeConfigSpec.ConfigValue<String> PYTHON;
    public static final ForgeConfigSpec.IntValue TIMEOUT_MS;
    public static final ForgeConfigSpec CONFIG;

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        PYTHON = builder.comment("CPython 3.15 executable path, or auto. No downloads are performed.")
                .define("pythonExecutable", "auto");
        TIMEOUT_MS = builder.comment("Maximum duration of a Python event, including API round trips.")
                .defineInRange("eventTimeoutMillis", 2000, 100, 30000);
        CONFIG = builder.build();
    }

    public CnpcScripting() {
        try {
            if (CnpcPlusApi.apiLevel() < 1 || !CnpcPlusApi.capabilities().containsAll(Set.of(
                    "script.completion.v1", "script.self-check.v1", "script.editor-providers.v1",
                    "script.page-context.v1", "script.editor-client-actions.v1", "script.lifecycle.v1", "script.metadata.v1")))
                throw new IllegalStateException("CNPC Scripts Engine Plus requires CNPCplus script API 1: " + CnpcPlusApi.buildId());
        } catch (LinkageError outdated) {
            throw new IllegalStateException("CNPC Scripts Engine Plus requires the updated CNPCplus 1.20.1 build with script API 1; the version number 4.2.0 alone is insufficient.", outdated);
        }
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, CONFIG);
        Languages.registerChecks();
        MinecraftForge.EVENT_BUS.addListener(this::stopped);
    }

    private void stopped(ServerStoppedEvent event) {
        Languages.closeAll();
        JvmExecutor.closeAll();
    }
}
