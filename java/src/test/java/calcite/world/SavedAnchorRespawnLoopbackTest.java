package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedAnchorRespawnLoopbackTest {
    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        SavedPlayerRespawnLoopbackTest.anchorFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved anchor: one owner-scoped charge, original sound/RNG, lit post-ACK chunk and exact explicit save/reopen; enclosed fallback leaves anchor untouched and peer unaffected");
    }
}
