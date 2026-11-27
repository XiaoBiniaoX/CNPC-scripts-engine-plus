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
import net.neoforged.api.distmarker.Dist;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import noppes.npcs.CustomEntities;
import noppes.npcs.client.gui.script.GuiScriptInterface;
import noppes.npcs.controllers.ScriptContainer;
import noppes.npcs.controllers.ScriptController;
import noppes.npcs.entity.EntityNPCInterface;
import noppes.npcs.entity.EntityCustomNpc;
import noppes.npcs.shared.client.gui.components.GuiButtonNop;
import noppes.npcs.shared.client.gui.components.GuiTextArea;
import bin.cnpcplus.script.client.ScriptTextArea;
import top.cnpcscripting.CnpcScripting;
import top.cnpcplus.api.script.ScriptPageApi;
import top.cnpcplus.api.script.ScriptLanguageApi;
import top.cnpcplus.api.script.ScriptEditorApi;
import top.cnpcplus.api.script.ScriptMetadataApi;
import bin.cnpcplus.script.client.SubGuiScriptLanguage;
import top.cnpcscripting.engine.Languages;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** Actual Minecraft GUI checks, loaded only by the verification source set. */
@EventBusSubscriber(modid = CnpcScripting.MOD_ID, value = Dist.CLIENT)
public final class ClientVerification {
    private static int phase;
    private static int ticks;
    private static GuiScriptInterface gui;

    @SubscribeEvent
    public static void tick(ClientTickEvent.Post event) {
        if (!Boolean.getBoolean("cnpcscripting.verify") || phase == 9) return;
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
                client.options.simulationDistance().set(5);
                if (Files.isDirectory(Path.of("saves/gui-verification"))) {
                    client.createWorldOpenFlows().openWorld("gui-verification", () -> client.setScreen(new TitleScreen()));
                } else {
                    client.createWorldOpenFlows().createFreshLevel("gui-verification",
                            new LevelSettings("CNPC Python GUI verification", GameType.CREATIVE, false,
                                    Difficulty.PEACEFUL, true, new GameRules(), WorldDataConfiguration.DEFAULT),
                            new WorldOptions(0, false, false),
                            registries -> registries.registryOrThrow(Registries.WORLD_PRESET)
                                    .getHolderOrThrow(WorldPresets.FLAT).value().createWorldDimensions(), client.screen);
                }
            } else if (phase == 1 && client.player != null && client.screen == null) {
                EntityNPCInterface npc = new EntityCustomNpc(CustomEntities.entityCustomNpc, client.level);
                npc.script.setLanguage(CnpcScripting.LANGUAGE);
                npc.script.setEnabled(true);
                ScriptContainer script = new ScriptContainer(npc.script);
                script.script = Files.readString(Path.of(System.getProperty("cnpcscripting.root"), "examples/npc_faction.py"));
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
                check(gui.methods.get(1).equals("interact"), "host retains raw hook names");
                // Drive the native chooser and its Done button in both directions.
                for (String selected : List.of("Java", CnpcScripting.LANGUAGE)) {
                    gui.buttonEvent(gui.getButton(103));
                    chooseLanguage(selected, false);
                    check(gui.handler.getLanguage().equals(ScriptLanguageApi.resolve(selected)), "chooser writes handler " + selected);
                }
                check(gui.handler.getLanguage().equals(ScriptLanguageApi.resolve(CnpcScripting.LANGUAGE)), "cycle back to Python");
                phase = 2;
                ticks = 0;
            } else if (phase == 2 && ++ticks == 10) {
                screenshot(client, "python-settings.png");
                gui.buttonEvent(gui.getTopButton(1));
                check(gui.get(3) instanceof ScriptTextArea, "CNPCplus editor integration");
                var help = ScriptTextArea.class.getDeclaredMethod("completionHelp");
                help.setAccessible(true);
                check(!help.invoke(gui.get(3)).toString().contains("cnpcscripting.completion"), "translated completion help");
                check(((GuiTextArea) gui.get(3)).getText().contains("def interact(event):"), "Python source shown");
                gui.getButton(99).onClick(0, 0);
                var scroll = gui.getScroll(1);
                scroll.listener.scrollDoubleClicked("damaged", scroll);
                check(((GuiTextArea) gui.get(3)).getText().contains("def damaged(event):"), "insert Python function");
                ((ScriptTextArea) gui.get(3)).simpleCheck();
                gui.save();
                check(gui.handler.getScripts().get(0).script.contains("def damaged(event):"), "GUI source saved");
                Files.writeString(Path.of("python-editor-source.py"), gui.handler.getScripts().get(0).script);
                phase = 3;
                ticks = 0;
            } else if (phase == 3 && ++ticks == 10) {
                screenshot(client, "python-editor.png");
                String savedSource = ((GuiTextArea) gui.get(3)).getText();
                List<String> choices = gui.languages.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).toList();
                List<String> editorResults = new ArrayList<>();
                for (String language : choices) {
                    var module = Languages.find(language);
                    if (module == null) continue;
                    gui.getButton(423).onClick(0, 0);
                    chooseLanguage(language, true);
                    check(ScriptPageApi.getLanguageOverride(gui.handler.getScripts().get(0)).equals(ScriptLanguageApi.resolve(language)),
                            "page chooser " + language);
                    check(gui.handler.getLanguage().equals(ScriptLanguageApi.resolve(CnpcScripting.LANGUAGE)), "page override retains default");
                    var hooks = ScriptMetadataApi.hooks("cnpcplus:npc", List.of("interact"));
                    String template = ScriptEditorApi.hookTemplate(language, hooks.getFirst());
                    check(gui.methods.contains("interact") && template.contains("interact("), "page hook template " + language);
                    check(((GuiTextArea) gui.get(3)).getText().equals(savedSource), "page switch preserves source");
                    check(ScriptEditorApi.highlight(new ScriptEditorApi.EditorSource(template,
                            ScriptLanguageApi.resolve(language), "cnpcplus:npc", hooks)).filter(spans -> !spans.isEmpty()).isPresent(), "lexical highlighting " + language);
                    editorResults.add("PASS page chooser / template / source preservation / highlight: " + language);
                }
                gui.getButton(423).onClick(0, 0);
                chooseLanguage("", true);
                check(ScriptPageApi.getLanguageOverride(gui.handler.getScripts().get(0)).isEmpty(), "inherit default restored");
                Files.writeString(Path.of("multilanguage-editor.txt"), String.join("\n", editorResults));
                Files.writeString(Path.of("verification-result.txt"),
                        "PASS: Minecraft client / integrated test world / language chooser Java-Python round trip / tooltip / CNPCplus editor / Python hook templates / template insertion / source save / non-JS check compatibility / translated completion help / six-language page chooser and highlighting / rendered screenshots\n");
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

    private static void chooseLanguage(String language, boolean page) {
        check(gui.getSubGui() instanceof SubGuiScriptLanguage, "CNPCplus language chooser");
        var values = new java.util.LinkedHashSet<String>();
        if (page) values.add("");
        gui.languages.keySet().stream().sorted().map(ScriptLanguageApi::resolve).forEach(values::add);
        ScriptLanguageApi.languages().forEach(value -> values.add(value.id()));
        String current = page ? ScriptPageApi.getLanguageOverride(gui.handler.getScripts().getFirst()) : gui.handler.getLanguage();
        values.add(ScriptLanguageApi.resolve(current));
        var chooser = (SubGuiScriptLanguage) gui.getSubGui();
        var scroll = chooser.getScroll(0);
        scroll.setSelectedIndex(new ArrayList<>(values).indexOf(ScriptLanguageApi.resolve(language)));
        chooser.scrollClicked(0, 0, 0, scroll);
        chooser.getButton(1).onClick(0, 0);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
