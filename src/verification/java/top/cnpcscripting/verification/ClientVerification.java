package top.cnpcscripting.verification;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import noppes.npcs.CustomEntities;
import noppes.npcs.client.gui.script.GuiScriptInterface;
import noppes.npcs.controllers.ScriptContainer;
import noppes.npcs.controllers.ScriptController;
import noppes.npcs.entity.EntityNPCInterface;
import noppes.npcs.entity.EntityCustomNpc;
import noppes.npcs.shared.client.gui.components.GuiButtonNop;
import noppes.npcs.shared.client.gui.components.GuiTextArea;
import top.cnpcplus.script.client.ScriptTextArea;
import top.cnpcscripting.CnpcScripting;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Actual Minecraft GUI checks, loaded only by the verification source set. */
@Mod.EventBusSubscriber(modid = CnpcScripting.MOD_ID, value = Dist.CLIENT)
public final class ClientVerification {
    private static int phase;
    private static int ticks;
    private static GuiScriptInterface gui;

    @SubscribeEvent
    public static void tick(TickEvent.ClientTickEvent event) {
        if (!Boolean.getBoolean("cnpcscripting.verify") || event.phase != TickEvent.Phase.END || phase == 9) return;
        Minecraft client = Minecraft.getInstance();
        try {
            if (phase == 0 && client.screen instanceof AccessibilityOnboardingScreen) {
                client.options.onboardAccessibility = false;
                client.options.save();
                client.setScreen(new TitleScreen());
            }
            if (phase == 0 && client.screen instanceof TitleScreen && client.getOverlay() == null) {
                phase = 1;
                client.options.renderDistance().set(2);
                client.options.simulationDistance().set(2);
                if (Files.isDirectory(Path.of("saves/gui-verification"))) {
                    client.createWorldOpenFlows().loadLevel(client.screen, "gui-verification");
                } else {
                    client.createWorldOpenFlows().createFreshLevel("gui-verification",
                            new LevelSettings("CNPC Python GUI verification", GameType.CREATIVE, false,
                                    Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                            new WorldOptions(0, false, false),
                            registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions());
                }
            } else if (phase == 1 && client.player != null && client.screen == null) {
                EntityNPCInterface npc = new EntityCustomNpc(CustomEntities.entityCustomNpc, client.level);
                npc.script.setLanguage(CnpcScripting.LANGUAGE);
                npc.script.setEnabled(true);
                ScriptContainer script = new ScriptContainer(npc.script);
                script.script = Files.readString(Path.of("../../examples/npc_faction.py"));
                npc.script.getScripts().add(script);
                gui = new GuiScriptInterface();
                gui.handler = npc.script;
                ScriptController.Instance.languages.keySet().forEach(language -> gui.languages.put(language, new ArrayList<>()));
                gui.languages.put("JavaScript", new ArrayList<>());
                gui.methods = new ArrayList<>(List.of("init", "interact", "damaged"));
                client.setScreen(gui);
                GuiButtonNop language = gui.getButton(103);
                check(language.getMessage().getString().equals(CnpcScripting.LANGUAGE), "Python language button");
                check(language.getTooltip() != null, "language tooltip");
                check(gui.methods.get(1).equals("def interact(event):\n    pass\n"), "Python hook templates");
                // Drive the existing language button, checking the handler changes too.
                language.onClick(0, 0);
                check(gui.handler.getLanguage().equals(language.getMessage().getString()), "language button writes handler");
                for (int i = 0; i < gui.languages.size() && !gui.handler.getLanguage().equals(CnpcScripting.LANGUAGE); i++) {
                    language.onClick(0, 0);
                }
                check(gui.handler.getLanguage().equals(CnpcScripting.LANGUAGE), "cycle back to Python");
                phase = 2;
                ticks = 0;
            } else if (phase == 2 && ++ticks == 10) {
                screenshot(client, "python-settings.png");
                gui.buttonEvent(gui.getTopButton(1));
                check(gui.get(3) instanceof ScriptTextArea, "CNPCplus editor integration");
                check(((GuiTextArea) gui.get(3)).getText().contains("def interact(event):"), "Python source shown");
                gui.getButton(99).onClick(0, 0);
                var scroll = gui.getScroll(1);
                scroll.listener.scrollDoubleClicked(gui.methods.stream()
                        .filter(method -> method.startsWith("def damaged(")).findFirst().orElseThrow(), scroll);
                check(((GuiTextArea) gui.get(3)).getText().contains("def damaged(event):"), "insert Python function");
                ((ScriptTextArea) gui.get(3)).simpleCheck();
                gui.save();
                check(gui.handler.getScripts().get(0).script.contains("def damaged(event):"), "GUI source saved");
                Files.writeString(Path.of("python-editor-source.py"), gui.handler.getScripts().get(0).script);
                phase = 3;
                ticks = 0;
            } else if (phase == 3 && ++ticks == 10) {
                screenshot(client, "python-editor.png");
                Files.writeString(Path.of("verification-result.txt"),
                        "PASS: Minecraft client / integrated test world / Python language button / language cycle / tooltip / CNPCplus editor / Python hook templates / template insertion / source save / non-JS check compatibility / rendered screenshots\n");
                LogUtils.getLogger().info("CNPC_PYTHON_CLIENT_VERIFICATION_PASS");
                phase = 9;
                client.stop();
            }
        } catch (Throwable exception) {
            LogUtils.getLogger().error("CNPC_PYTHON_CLIENT_VERIFICATION_FAIL", exception);
            try { Files.writeString(Path.of("verification-result.txt"), "FAIL: " + exception); }
            catch (java.io.IOException writeFailure) { exception.addSuppressed(writeFailure); }
            phase = 9;
            client.stop();
        }
    }

    private static void screenshot(Minecraft client, String name) throws java.io.IOException {
        try (var image = Screenshot.takeScreenshot(client.getMainRenderTarget())) {
            image.writeToFile(Path.of(name));
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
