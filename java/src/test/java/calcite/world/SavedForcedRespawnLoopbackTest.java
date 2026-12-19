package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedForcedRespawnLoopbackTest {
    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        SavedPlayerRespawnLoopbackTest.forcedFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved forced respawn: original one-tenth-height placement and saved facing, solid-above fallback; exact wire, ACK, source peer and unchanged saves");
    }
}
