package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedPlayLivenessTest {
    public static void main(String[] args)throws Exception {
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        SharedSavedWorldDistanceTest.watchdogFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved Play liveness: exact overdue and wrong-echo terminal packets, deferred owner quit, identical surviving holder, independent chunks/movement and zero writes");
        System.out.println("ok");
    }
}
