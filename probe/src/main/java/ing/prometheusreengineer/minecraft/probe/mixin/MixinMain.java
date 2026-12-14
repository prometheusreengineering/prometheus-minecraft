package ing.prometheusreengineer.minecraft.probe.mixin;

import ing.prometheusreengineer.minecraft.probe.ProbeChecks;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The game's entry point: unobfuscated on every Minecraft version and loader, and loaded by the game's class loader
 * once the loader is done. Reaching it proves the core registered the probe's mixin config where Mixin reads it.
 */
@Mixin(targets = "net.minecraft.client.main.Main", remap = false)
public abstract class MixinMain {
    @Inject(method = "main", at = @At("HEAD"), remap = false)
    private static void prometheus$probe(String[] args, CallbackInfo ci) {
        try {
            ProbeChecks.mainReached();
        } catch (Throwable t) {
            // the game must start whatever the probe does; ProbeChecks reports a main it never saw
        }
    }
}
