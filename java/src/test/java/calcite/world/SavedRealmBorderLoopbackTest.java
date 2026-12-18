package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedRealmBorderLoopbackTest {
    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Saved realm border skipped: requires verified pinned local registries");return;}
        SharedSavedWorldDistanceTest.canonicalBorderFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved border: verified canonical per-realm initialization and rounded-grid movement, original correction and independent encrypted peer, no writes");
    }
}
