package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedBedRespawnLoopbackTest {
    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){StandaloneSkip.missing("CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        SavedPlayerRespawnLoopbackTest.bedFixtures(PinnedVanillaRegistrySnapshot.load(Path.of(asset)));
        System.out.println("Saved bed respawn: verified player bed data and native second-offset landing; blocked-bed warning and true saved fallback; effect fenced by fresh teleport ACK and independent peer");
    }
}
