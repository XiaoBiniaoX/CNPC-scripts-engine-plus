package top.cnpcscripting.mixin;

import net.minecraft.nbt.NBTTagCompound;
import noppes.npcs.controllers.ScriptContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Translate the addon's old save key before the host reads its own public page state. */
@Mixin(value = ScriptContainer.class, remap = false, priority = 1100)
public abstract class LegacyLanguageNbtMixin {
    @Inject(method = "readFromNBT", at = @At("HEAD"), require = 1)
    private void cnpcscripting$migrate(NBTTagCompound tag, CallbackInfo ci) {
        if (!tag.hasKey("CNPCPlusLanguage") && tag.hasKey("CNPCScriptingLanguage", 8))
            tag.setString("CNPCPlusLanguage", tag.getString("CNPCScriptingLanguage"));
    }
}
