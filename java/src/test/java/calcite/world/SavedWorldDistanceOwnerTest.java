package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.Path;

public final class SavedWorldDistanceOwnerTest {
    public static void main(String[] args)throws Exception{
        String file=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(file==null){System.out.println("Saved distance loopback skipped: requires the pinned local registry export");return;}
        SavedWorldTcpAdmissionTest.withDistance(PinnedVanillaRegistrySnapshot.load(Path.of(file)));
        System.out.println("Saved distance: encrypted owner join, gated Anvil packet reads, deferred movement levels, incomplete entity neighborhood, and clean holder drain");
    }
}
