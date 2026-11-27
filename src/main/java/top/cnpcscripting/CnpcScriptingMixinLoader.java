package top.cnpcscripting;

import java.util.Collections;
import java.util.List;
import zone.rong.mixinbooter.ILateMixinLoader;

/** No CNPC imports: MixinBooter discovers this before CNPC classes may be loaded. */
public final class CnpcScriptingMixinLoader implements ILateMixinLoader {
    @Override public List<String> getMixinConfigs() {
        return Collections.singletonList("mixins.cnpcscripting.json");
    }
}
