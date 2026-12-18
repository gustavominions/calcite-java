package calcite.world;

import calcite.runtime.PlayerSaveFiles;
import calcite.runtime.SavedPlayerPosition;
import calcite.runtime.SavedPlayerPosition.Position;
import calcite.runtime.SavedPlayerPosition.Rotation;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.util.*;
import static calcite.world.SavedRealmTransferTest.*;

public final class SavedRealmPosePersistenceTest {
    public static void main(String[] args)throws Exception{
        String asset=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(asset==null){System.out.println("Saved realm pose persistence skipped: requires the verified local registry export");return;}
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(asset));
        Path scene=Files.createTempDirectory("calcite-transfer-pose-");
        try{
            var root=Files.createDirectory(scene.resolve("source"));
            var other=Files.createDirectory(scene.resolve("unrelated-world"));
            SavedWorldStartTest.setUp(root);plantWall(root);
            SavedWorldStartTest.setUp(other);
            Path verified=file(root,PROFILE.id(),".dat"), claimed=file(root,CLAIMED,".dat");
            var store=new PlayerSaveFiles(verified.getParent(),Clock.systemUTC());
            var prior=store.load(PROFILE.id()).orElseThrow().data();
            var fields=new LinkedHashMap<>(prior.children());fields.put("fixture_marker",new StringTag("untouched carried player data"));
            store.save(PROFILE.id(),new CompoundTag(fields));
            store.save(CLAIMED,PlayerSaveFiles.withPose(null,FROM,new Position(-.75,65,-.25),new Rotation(60,-13)));

            byte[] original=Files.readAllBytes(verified), unverified=Files.readAllBytes(claimed);
            var allBefore=snapshot(root);
            var story=readScene(root);
            var wonBefore=snapshot(other);
            try(var foreign=SavedWorldStart.open(other)){
                var write=cycle(root,registry,story,foreign,Persistence.TRANSFER);
                require(write!=null,"missing applied pose plan");
            }
            equalSnapshots(wonBefore,snapshot(other));
            byte[] saved=Files.readAllBytes(verified), previous=Files.readAllBytes(file(root,PROFILE.id(),".dat_old"));
            require(!Arrays.equals(original,saved)&&Arrays.equals(original,previous),"verified .dat / .dat_old replacement order");
            require(Arrays.equals(unverified,Files.readAllBytes(claimed)),"client-claimed identity was written");
            var doc=store.load(PROFILE.id()).orElseThrow().data();
            equal(doc.children().get("UUID"),new IntArrayTag(new int[]{0,501,0,1}));
            equal(doc.children().get("Dimension"),new StringTag(TO));
            equal(doc.children().get("Pos"),new ListTag(6,List.of(new DoubleTag(8.5),new DoubleTag(64),new DoubleTag(8.65))));
            equal(doc.children().get("Rotation"),new ListTag(5,List.of(new FloatTag(39),new FloatTag(9))));
            equal(doc.children().get("fixture_marker"),new StringTag("untouched carried player data"));
            equal(doc.children().get("SelectedItemSlot"),new IntTag(5));
            equal(doc.children().get("PortalCooldown"),new IntTag(9));
            equal(new SavedPlayerPosition(Optional.of(TO),Optional.of(new Position(8.5,64,8.65)),
                    Optional.of(new Rotation(39,9)),Optional.empty()),SavedPlayerPosition.read(doc));
            var afterSave=snapshot(root);
            allBefore.remove(root.relativize(verified));allBefore.remove(root.relativize(file(root,PROFILE.id(),".dat_old")));
            var afterOther=new HashMap<>(afterSave);afterOther.remove(root.relativize(verified));afterOther.remove(root.relativize(file(root,PROFILE.id(),".dat_old")));
            equalSnapshots(allBefore,afterOther);

            // A distinct world lock, network session, admitted entity and collision world reopen the saved destination.
            var orphaned=cycle(root,registry,story,null,Persistence.REOPEN);
            require(orphaned!=null,"reopen did not actually produce an unused detached pose");
            try{orphaned.write();throw new AssertionError("stale lock wrote a player save");}
            catch(IOException denied){require(denied.getMessage().contains("lease ended"),"wrong stale-lock rejection "+denied);}
            equalSnapshots(afterSave,snapshot(root));

            String export=System.getenv("CALCITE_TEST_REALM_POSE_EXPORT");
            if(export!=null){
                Path to=Path.of(export);
                Files.copy(verified,to.resolve("landed.dat"));
                Files.copy(file(root,PROFILE.id(),".dat_old"),to.resolve("departed.dat"));
            }
            System.out.println("Saved realm pose: authenticated wrong-world and stale transfer fences, moved destination saved under held lock, original Calx-shaped NBT and encrypted reopen");
        }finally{
            try(var paths=Files.walk(scene)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    private static Path file(Path root,UUID id,String suffix){return root.resolve("players/data/"+id+suffix);}
    private static Map<Path,byte[]> snapshot(Path directory)throws IOException{
        var out=new HashMap<Path,byte[]>();
        try(var paths=Files.walk(directory)){
            for(Path p:paths.filter(Files::isRegularFile).toList())
                if(!p.getFileName().toString().equals("session.lock"))out.put(directory.relativize(p),Files.readAllBytes(p));
        }
        return out;
    }
    private static void equalSnapshots(Map<Path,byte[]> left,Map<Path,byte[]> right){
        equal(left.keySet(),right.keySet());
        for(var e:left.entrySet())require(Arrays.equals(e.getValue(),right.get(e.getKey())),"unrelated file modified: "+e.getKey());
    }
}
