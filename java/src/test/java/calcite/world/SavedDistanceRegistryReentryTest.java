package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedDistanceRegistryReentryTest {
    public static void main(String[] args)throws Exception{
        String file=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(file==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        SharedSavedWorldDistanceTest.withRegistryResume(PinnedVanillaRegistrySnapshot.load(Path.of(file)));
        System.out.println("Saved distance registry reentry: two real encrypted peers, original ticket holder identity and Anvil reader retained, custom registry and wrong-realm resume fail closed");
    }
}
