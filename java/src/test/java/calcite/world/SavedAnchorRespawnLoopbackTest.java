package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedAnchorRespawnLoopbackTest {
    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Saved anchor respawn skipped: requires verified pinned local registries");return;}
        SavedPlayerRespawnLoopbackTest.anchorFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved anchor: one owner-scoped charge, original sound/RNG, lit post-ACK chunk and exact explicit save/reopen; enclosed fallback leaves anchor untouched and peer unaffected");
    }
}
