package calcite.world;

import calcite.runtime.StockMapScaling;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.wire.StockItemTransient.MapStep;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermission;
import java.util.*;

public final class StockMapFamilyRecoveryTest {
    private static final String PREFIX="data/minecraft/maps/";
    private static final StockMapScaling.MapData SOURCE=new StockMapScaling.MapData("minecraft:overworld",0,0,0,true,false,false);
    private static final StockMapScaling.MapData SCALED=new StockMapScaling.MapData("minecraft:overworld",64,64,1,true,false,false);

    public static void main(String[] args)throws Exception {
        var scratch=Files.createTempDirectory("calcite-map-family");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("rescue"));
            SavedWorldStartTest.setUp(root);
            var maps=root.resolve(PREFIX);
            var index=maps.resolve("last_id.dat");
            var zero=maps.resolve("0.dat");
            var one=maps.resolve("1.dat");
            WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),index(0));
            WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(zero),SOURCE.freshData());
            byte[] oldIndex=Files.readAllBytes(index),original=Files.readAllBytes(zero);
            byte[] savedIndex,savedMap;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                var owner=world.stockMapScaling();
                assert owner.apply(0)==0;
                if(Files.getFileStore(index).supportsFileAttributeView("posix")){
                    var permissions=Files.getPosixFilePermissions(index);
                    try{
                        Files.setPosixFilePermissions(index,Set.of(PosixFilePermission.OWNER_READ));
                        if(!Files.isWritable(index)){
                            try{owner.process(scale(0));throw new AssertionError("readonly map index accepted");}
                            catch(UncheckedIOException expected){}
                            assert Arrays.equals(oldIndex,Files.readAllBytes(index));
                            assert Files.notExists(one)&&read(logs).batches().isEmpty();
                        }
                    }finally{Files.setPosixFilePermissions(index,permissions);}
                }
                world.rescueTick(41);
                assert id(owner.process(scale(0)))==1;
                assert owner.apply(1)==1;
                savedIndex=Files.readAllBytes(index);savedMap=Files.readAllBytes(one);
                assert number(index)==1;
                assert data(one).equals(SCALED.freshData());
                assert Arrays.equals(original,Files.readAllBytes(zero));
                var batches=read(logs).batches();
                assert batches.size()==1:"native map allocation had no grouped journal witness";
                assert batches.getFirst().tick()==41;
                var records=batches.getFirst().records();
                assert records.stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(PREFIX+"last_id.dat",PREFIX+"1.dat"));
                assert records.stream().allMatch(r->r.tick()==41);
                assert Arrays.equals(records.get(0).payload(),savedIndex)&&Arrays.equals(records.get(1).payload(),savedMap);
            }
            // Restore the previous index image and lose the fresh map, as if
            // the synced journal survived the interrupted pair publication.
            Files.write(index,oldIndex);Files.delete(one);
            var two=maps.resolve("2.dat");
            byte[] indexTwo,mapTwo;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(savedIndex,Files.readAllBytes(index));
                assert Arrays.equals(savedMap,Files.readAllBytes(one));
                assert Arrays.equals(original,Files.readAllBytes(zero));
                var owner=world.stockMapScaling();
                assert owner.apply(1)==1;
                world.rescueTick(42);assert id(owner.process(scale(0)))==2;
                assert data(two).equals(SCALED.freshData())&&number(index)==2;
                indexTwo=Files.readAllBytes(index);mapTwo=Files.readAllBytes(two);
            }
            // The index-first boundary may instead survive while the map doesn't.
            Files.delete(two);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20)){
                assert Arrays.equals(indexTwo,Files.readAllBytes(index));
                assert Arrays.equals(mapTwo,Files.readAllBytes(two));
                assert world.stockMapScaling().apply(2)==1;
            }
            // A cached last ID must never overwrite a newer external index.
            // Exercise this with no active journal: no earlier recovery record
            // is intentionally left competing with the fixture's external edit.
            try(var world=SavedWorldStart.open(root)){
                var owner=world.stockMapScaling();
                assert id(owner.process(scale(0)))==3;
                WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),index(77));
                byte[] external=Files.readAllBytes(index);
                try{owner.process(scale(0));throw new AssertionError("cached map index overwrote external owner");}
                catch(UncheckedIOException expected){
                    assert Arrays.equals(external,Files.readAllBytes(index));
                    assert Files.notExists(maps.resolve("4.dat"));
                }
            }
            staleWitness(root.resolve("data/minecraft/fixture-map-family"));
            System.out.println("StockMapFamilyRecoveryTest: actual map result scaling, index+map one journal, exact cold restore and next ID, readonly/stale refusal");
        }finally{try(var paths=Files.walk(scratch)){for(var f:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }

    private static void staleWitness(Path folder)throws Exception{
        var index=folder.resolve("last_id.dat");var map=folder.resolve("1.dat");
        var before=WorldTimeFiles.writeMapData(WorldTimeFiles.Image.capture(index),index(0));
        byte[] external=AnvilCompression.GZIP.compress(calcite.wire.NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                "DataVersion",new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION),"data",SOURCE.freshData())))));
        try{
            WorldTimeFiles.writeMapFamily(before,index(1),WorldTimeFiles.Image.capture(map),SCALED.freshData(),()->{},stages->{
                assert stages.size()==2&&stages.getFirst().target().equals(index)&&stages.getLast().target().equals(map);
                Files.write(map,external,StandardOpenOption.CREATE_NEW);
            });
            throw new AssertionError("map allocation overwrote target created during witness");
        }catch(IOException expected){
            assert Arrays.equals(before.bytes(),Files.readAllBytes(index));
            assert Arrays.equals(external,Files.readAllBytes(map));
        }
    }

    private static Stack scale(int id){
        return new Stack(StockItemData.id("minecraft:filled_map"),1,List.of(new Change(Component.MAP_ID,new NumberValue(id)),
                new Change(Component.MAP_POST_PROCESSING,MapStep.SCALE)));
    }

    private static int id(Stack stack){
        assert stack.patch().stream().noneMatch(c->c.component()==Component.MAP_POST_PROCESSING);
        return ((NumberValue)stack.patch().stream().filter(c->c.component()==Component.MAP_ID).findFirst().orElseThrow().value()).value();
    }

    private static CompoundTag index(int id){return new CompoundTag(Map.of("map",new IntTag(id)));}
    private static int number(Path path)throws IOException{return ((IntTag)data(path).children().get("map")).value();}
    private static CompoundTag data(Path path)throws IOException{
        return (CompoundTag)((CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(path)).tag()).children().get("data");
    }

    private static RescueJournalFrames.Read read(Path logs)throws IOException{
        var journal=RescueJournalFrames.read(Files.readAllBytes(logs.resolve("journal-1.bin")));
        assert journal.problem()==null&&journal.torn()==0;return journal;
    }
}
