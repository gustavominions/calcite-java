package calcite.world;

import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.nio.file.*;
import java.util.*;
import static calcite.world.SavedRealmTransferTest.*;
import static calcite.world.SavedWorldTcpAdmissionTest.bytesByRelativePath;
import static calcite.world.SavedWorldTcpAdmissionTest.checkSavedBytes;

public final class SavedRealmDistanceTransferTest {
    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Two-graph realm transfer skipped: requires the verified local pinned registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        var path=Files.createTempDirectory("calcite-distance-realms-");
        try{
            SavedWorldStartTest.setUp(path);plantWall(path);
            var content=bytesByRelativePath(path);
            cycle(path,registry,readScene(path),null,Persistence.NONE,new DistanceProbe());
            checkSavedBytes(path,content);
            System.out.println("Two-graph saved realm transfer: exact locked Anvil cohorts, one membership handoff, deferred graph phases, target ACK gating and clean owner drain");
        }finally{
            try(var paths=Files.walk(path)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
}
