package ing.prometheusreengineer.minecraft.loader.core;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PatchInitTest {
    @BeforeEach
    void setUp() throws IOException {
        TestSupport.reset(TestSupport.folder());
        TestPatches.calls.clear();
    }

    @AfterEach
    void tearDown() {
        TestSupport.clear();
    }

    private static String name(Class<?> type) {
        return type.getName();
    }

    @Test
    void initializesEveryPendingPatchOnce() {
        System.setProperty(PatchInit.PLATFORM, "fabric");
        System.setProperty(PatchInit.CORE_VERSION, "2.1.0");
        System.setProperty(PatchInit.PENDING, PatchInit.encode(Arrays.asList(
                new String[]{"failing", name(TestPatches.Failing.class)},
                new String[]{"missing", "com.example.Missing"},
                new String[]{"wrong", name(TestPatches.NotAPatch.class)},
                new String[]{"working", name(TestPatches.Working.class)})));

        PatchInit.runPending();
        PatchInit.runPending();

        assertEquals(Arrays.asList("failing", "working fabric 2.1.0"), TestPatches.calls, "a failure doesn't stop the rest");
        assertNull(System.getProperty(PatchInit.PENDING));
    }

    @Test
    void withoutPlatformOrVersion() {
        System.setProperty(PatchInit.PENDING, "working=" + name(TestPatches.Working.class));
        PatchInit.runPending();
        assertEquals(Collections.singletonList("working unknown unknown"), TestPatches.calls);
    }

    @Test
    void nothingPending() {
        PatchInit.runPending();
        assertTrue(TestPatches.calls.isEmpty());
    }

    @Test
    void theMixinPluginRunsItAndAppliesNothing() {
        System.setProperty(PatchInit.PENDING, "working=" + name(TestPatches.Working.class));
        PatchInitPlugin plugin = new PatchInitPlugin();
        plugin.onLoad("ing.prometheusreengineer.minecraft.loader.core.mixin");
        assertEquals(1, TestPatches.calls.size());

        assertNull(plugin.getRefMapperConfig());
        assertNull(plugin.getMixins());
        assertFalse(plugin.shouldApplyMixin("a.Target", "a.Mixin"));
        plugin.acceptTargets(Collections.emptySet(), Collections.emptySet());
        plugin.preApply("a.Target", null, "a.Mixin", null);
        plugin.postApply("a.Target", null, "a.Mixin", null);
    }

    @Test
    void entries() {
        assertTrue(PatchInit.entries(null).isEmpty());
        List<String[]> entries = PatchInit.entries("a=b.C\nno-equals\n=b.C\na=\n\nd=e.F=G");
        assertEquals(2, entries.size());
        assertEquals(Arrays.asList("a", "b.C"), Arrays.asList(entries.get(0)));
        assertEquals(Arrays.asList("d", "e.F=G"), Arrays.asList(entries.get(1)), "split at the first =");
        assertEquals("a=b.C\nd=e.F", PatchInit.encode(Arrays.asList(new String[]{"a", "b.C"}, new String[]{"d", "e.F"})));
    }
}
