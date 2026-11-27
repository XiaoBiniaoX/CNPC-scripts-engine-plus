package top.cnpcscripting.mixin;

import noppes.npcs.controllers.ScriptController;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import top.cnpcscripting.engine.Languages;

@Mixin(value = ScriptController.class, remap = false)
public abstract class ScriptControllerMixin {
    @Inject(method = "<init>", at = @At("RETURN"))
    private void cnpcscripting$register(CallbackInfo ci) {
        ScriptController controller = (ScriptController) (Object) this;
        Languages.register(controller);
    }
}
