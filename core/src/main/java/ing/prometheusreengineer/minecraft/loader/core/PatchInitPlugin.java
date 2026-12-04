package ing.prometheusreengineer.minecraft.loader.core;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/**
 * The plugin of the core's own mixin config ({@code prometheus-core.mixins.json}, which has no mixins). Mixin loads it
 * through the game's class loader when it prepares the configs, after the patch jars are on the class path and before
 * any patch mixin applies, so {@link #onLoad} is when {@link PatchInit} runs on platforms where stage 0 can't hand the
 * core the game's class loader itself: ModLauncher, whose GAME layer only exists after the scan, and NeoForge without
 * ModLauncher (FML 11+), which reads the config from this jar's {@code MixinConfigs} manifest entry.
 */
public class PatchInitPlugin implements IMixinConfigPlugin {
    @Override
    public void onLoad(String mixinPackage) {
        PatchInit.runPending();
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        return false;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {
    }
}
