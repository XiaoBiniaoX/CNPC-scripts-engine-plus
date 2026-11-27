package top.cnpcscripting.mixin;

import net.minecraft.nbt.CompoundTag;
import noppes.npcs.controllers.IScriptExecutor;
import noppes.npcs.controllers.IScriptHandler;
import noppes.npcs.controllers.ScriptContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.cnpcscripting.api.ScriptPage;
import top.cnpcplus.script.ScriptDiagnostics;
import top.cnpcplus.api.script.ScriptPageApi;

import java.util.List;

@Mixin(value = ScriptContainer.class, remap = false)
public abstract class ScriptContainerMixin implements ScriptPage {
    @Shadow private IScriptExecutor executor;
    @Shadow private IScriptHandler handler;
    @Shadow private String currentScriptLanguage;
    @Unique private String cnpcscripting$pageLanguage = "";

    @Override public String cnpcscripting$language() { return cnpcscripting$pageLanguage; }

    @Override public String cnpcscripting$effectiveLanguage() {
        return ScriptPageApi.describeEditor((ScriptContainer) (Object) this, handler,
                ScriptPageApi.carrier(handler), List.of()).effectiveLanguage();
    }

    @Override public void cnpcscripting$language(String language) {
        if (cnpcscripting$pageLanguage.equals(language)) return;
        cnpcscripting$pageLanguage = language;
        cnpcscripting$closeExecutor();
        ScriptDiagnostics.clearRuntime((ScriptContainer) (Object) this);
    }

    @Unique private void cnpcscripting$closeExecutor() {
        if (executor != null) executor.close();
        executor = null;
        currentScriptLanguage = null;
    }

    @Inject(method = "load", at = @At("HEAD"))
    private void cnpcscripting$reload(CompoundTag tag, CallbackInfo ci) {
        cnpcscripting$closeExecutor();
        cnpcscripting$pageLanguage = tag.getString("CNPCScriptingLanguage");
    }

    @Inject(method = "save", at = @At("RETURN"))
    private void cnpcscripting$saveLanguage(CompoundTag tag, CallbackInfoReturnable<CompoundTag> cir) {
        if (cnpcscripting$pageLanguage.isEmpty()) cir.getReturnValue().remove("CNPCScriptingLanguage");
        else cir.getReturnValue().putString("CNPCScriptingLanguage", cnpcscripting$pageLanguage);
    }

    @ModifyVariable(method = "getOrCreateExecutor", at = @At("HEAD"), argsOnly = true)
    private String cnpcscripting$executorLanguage(String language) {
        return cnpcscripting$effectiveLanguage();
    }

    @Inject(method = "run(Ljava/lang/String;Ljava/lang/Object;)V", at = @At("HEAD"), cancellable = true)
    private void cnpcscripting$switch(String type, Object event, CallbackInfo ci) {
        if (!ScriptPageApi.canRun((ScriptContainer) (Object) this, handler)) {
            cnpcscripting$closeExecutor();
            ci.cancel();
            return;
        }
        // CNPC checks errored/unknown functions before switching its executor.
        if (executor != null && !cnpcscripting$effectiveLanguage().equals(currentScriptLanguage))
            cnpcscripting$closeExecutor();
    }
}
