package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SameRealmSavedRespawnTest {
    public static void main(String[] args)throws Exception{
        String file=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(file==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        SavedPlayerRespawnLoopbackTest.sameRealmFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(file)));
        System.out.println("Same-realm saved respawn: exact native frames, one retained holder and live peer, separate old batch credit and new teleport gates");
    }
}
