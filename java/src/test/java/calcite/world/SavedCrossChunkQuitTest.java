package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedCrossChunkQuitTest {
    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Cross-chunk quit skipped: requires verified pinned local registries");return;}
        SharedSavedWorldDistanceTest.crossQuitFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved cross-chunk quit: native 992 to 961 holder reclamation with surviving 29/30 simulation and unchanged holder, then independently moving peer and full drain");
    }
}
