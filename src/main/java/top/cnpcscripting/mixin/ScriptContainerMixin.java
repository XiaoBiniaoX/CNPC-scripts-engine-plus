package top.cnpcscripting.mixin;

import net.minecraft.nbt.CompoundTag;
import noppes.npcs.controllers.ScriptContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import top.cnpcplus.api.script.ScriptLanguageApi;

/** One-way save migration only. CNPCplus owns all page state and runtime behavior. */
@Mixin(value = ScriptContainer.class, remap = false)
public abstract class ScriptContainerMixin {
    @ModifyVariable(method = "load(Lnet/minecraft/nbt/CompoundTag;)V", at = @At("HEAD"), argsOnly = true)
    private CompoundTag cnpcscripting$migrateLanguage(CompoundTag saved) {
        if (saved.contains("CNPCPlusLanguage") || !saved.contains("CNPCScriptingLanguage")) return saved;
        CompoundTag migrated = saved.copy();
        migrated.putString("CNPCPlusLanguage", ScriptLanguageApi.resolve(saved.getString("CNPCScriptingLanguage")));
        return migrated;
    }

    @Inject(method = "save(Lnet/minecraft/nbt/CompoundTag;)Lnet/minecraft/nbt/CompoundTag;", at = @At("RETURN"))
    private void cnpcscripting$removeLegacyKey(CompoundTag saved, CallbackInfoReturnable<CompoundTag> cir) {
        cir.getReturnValue().remove("CNPCScriptingLanguage");
    }
}
