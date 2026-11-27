package top.cnpcscripting.mixin;

import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import noppes.npcs.client.gui.script.GuiScriptInterface;
import noppes.npcs.client.gui.util.GuiNPCInterface;
import noppes.npcs.controllers.IScriptHandler;
import noppes.npcs.shared.client.gui.components.GuiButtonNop;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.cnpcscripting.api.ScriptPage;
import top.cnpcscripting.client.LanguagePanel;
import top.cnpcplus.api.script.client.ScriptEditorClientApi;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;

@Mixin(value = GuiScriptInterface.class, remap = false, priority = 900)
public abstract class GuiScriptMixin extends GuiNPCInterface {
    @Shadow private int activeTab;
    @Inject(method = "init", at = @At("HEAD"), remap = true)
    private void cnpcscripting$registerPageAction(CallbackInfo ci) {
        // EditorSession has no mutable CNPC page settings. Keep that native bridge here;
        // the public host owns action buttons, layout, draft flushing and refresh.
        var screen = new WeakReference<>((GuiScriptInterface) (Object) this);
        int tab = activeTab;
        ScriptEditorClientApi.registerAction("cnpcscripting:page-language",
                ScriptEditorClientApi.Placement.LANGUAGE_ACTION, context -> true, (session, available) -> {
                    GuiScriptInterface gui = screen.get();
                    if (gui == null) return List.of();
                    if (tab < 1 || tab > gui.handler.getScripts().size()) return List.of();
                    ScriptPage page = (ScriptPage) gui.handler.getScripts().get(tab - 1);
                    return List.of(new ScriptEditorClientApi.Action(page.cnpcscripting$language().isEmpty()
                            ? "cnpcscripting.language.inherit" : page.cnpcscripting$language(), active -> {
                        List<String> choices = new ArrayList<>();
                        choices.add("");
                        gui.languages.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).forEach(choices::add);
                        active.openSubGui(new LanguagePanel(choices, page.cnpcscripting$language(), selected -> {
                            page.cnpcscripting$language(selected);
                            active.refresh();
                        }));
                    }));
                });
    }

    @Inject(method = "init", at = @At("RETURN"), remap = true)
    private void cnpcscripting$languageHelp(CallbackInfo ci) {
        GuiScriptInterface gui = (GuiScriptInterface) (Object) this;
        GuiButtonNop language = gui.getButton(103);
        if (language != null) {
            language.setMessage(Component.literal(gui.handler.getLanguage()));
            language.setTooltip(Tooltip.create(Component.translatable("cnpcscripting.language.tooltip")));
        }
    }

    @Inject(method = "buttonEvent", at = @At("HEAD"), cancellable = true)
    private void cnpcscripting$selectLanguage(GuiButtonNop button, CallbackInfo ci) {
        if (button.id != 103) return;
        GuiScriptInterface gui = (GuiScriptInterface) (Object) this;
        List<String> choices = new ArrayList<>();
        button.setMessage(Component.literal(gui.handler.getLanguage()));
        gui.languages.keySet().stream().sorted(String.CASE_INSENSITIVE_ORDER).forEach(choices::add);
        gui.setSubGui(new LanguagePanel(choices, gui.handler.getLanguage(), selected -> {
            gui.handler.setLanguage(selected);
            gui.init();
        }));
        ci.cancel();
    }

    @Redirect(method = "buttonEvent", at = @At(value = "INVOKE",
            target = "Lnoppes/npcs/controllers/IScriptHandler;getLanguage()Ljava/lang/String;"))
    private String cnpcscripting$linkedLanguage(IScriptHandler handler) {
        return activeTab > 0 && activeTab <= handler.getScripts().size()
                ? ((ScriptPage) handler.getScripts().get(activeTab - 1)).cnpcscripting$effectiveLanguage()
                : handler.getLanguage();
    }
}
