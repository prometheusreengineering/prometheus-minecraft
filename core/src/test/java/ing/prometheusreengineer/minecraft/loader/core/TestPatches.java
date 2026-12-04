package ing.prometheusreengineer.minecraft.loader.core;

import ing.prometheusreengineer.minecraft.patch.PatchContext;
import ing.prometheusreengineer.minecraft.patch.PrometheusPatch;

import java.util.ArrayList;
import java.util.List;

/**
 * Patch entry points for {@link PatchInit}: each records the context it was given.
 */
final class TestPatches {
    private TestPatches() {}

    static final List<String> calls = new ArrayList<>();

    public static class Working implements PrometheusPatch {
        @Override
        public void init(PatchContext context) {
            calls.add(context.project() + " " + context.platform() + " " + context.coreVersion());
        }
    }

    public static class Failing implements PrometheusPatch {
        @Override
        public void init(PatchContext context) throws Exception {
            calls.add("failing");
            throw new Exception("broken patch");
        }
    }

    public static class NotAPatch {
    }
}
