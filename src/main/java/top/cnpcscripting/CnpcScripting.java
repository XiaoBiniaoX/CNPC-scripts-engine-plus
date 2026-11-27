package top.cnpcscripting;

import net.minecraftforge.common.config.Configuration;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;
import top.cnpcscripting.engine.Languages;
import top.cnpcscripting.python.PythonLanguage;

@Mod(modid = CnpcScripting.MOD_ID, name = "CNPC Scripts Engine Plus", version = "1.0.0",
        acceptedMinecraftVersions = "[1.12.2]", dependencies = "required-after:customnpcs;required-after:cnpcplus;required-after:mixinbooter")
public final class CnpcScripting {
    public static final String MOD_ID = "cnpcscripting";
    public static final String LANGUAGE = PythonLanguage.NAME;
    public static String pythonExecutable = "auto";
    public static int eventTimeoutMillis = 2000;

    @Mod.EventHandler public void preInit(FMLPreInitializationEvent event) {
        Configuration config = new Configuration(event.getSuggestedConfigurationFile());
        pythonExecutable = config.getString("pythonExecutable", "general", "auto", "CPython 3.15 executable, or auto; no automatic downloads.");
        eventTimeoutMillis = config.getInt("eventTimeoutMillis", "general", 2000, 100, 30000, "Python event/callback deadline including Java bridge calls.");
        if (config.hasChanged()) config.save();
        Languages.register();
    }
}
