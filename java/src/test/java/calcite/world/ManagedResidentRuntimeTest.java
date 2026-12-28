package calcite.world;

import calcite.ServerMain;
import calcite.runtime.*;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;

public final class ManagedResidentRuntimeTest {
    private static final String NAME="local:resident",TYPE="minecraft:the_end",GEN="minecraft:end";
    private static final ChunkPos CENTER=new ChunkPos(100,100);
    private static final CompoundTag DESCRIPTOR=new CompoundTag(Map.of("seed",new LongTag(5),"dimension_type",new StringTag(TYPE),"generator",new StringTag(GEN)));
    private static final IntArrayTag UUID=new IntArrayTag(new int[]{1,2,3,4});
    private static final ListTag POS=new ListTag(6,List.of(new DoubleTag(1608.5),new DoubleTag(200),new DoubleTag(1608.5)));
    private static final CompoundTag ITEM=new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(3)));
    private static final ListTag ZERO=new ListTag(6,List.of(new DoubleTag(0),new DoubleTag(0),new DoubleTag(0)));
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag item(){return new CompoundTag(Map.of("id",new StringTag("minecraft:item"),"UUID",UUID,
            "Pos",POS,"Motion",ZERO,"NoGravity",new ByteTag((byte)1),"Age",new ShortTag((short)100),
            "PickupDelay",new ShortTag((short)80),"Health",new ShortTag((short)5),"Item",ITEM));}
    private static ItemEntityAnvil storage(Path root){return new ItemEntityAnvil(root.resolve("dimensions/local/resident/entities"));}
    private static void row(Path root,int age,int pickup)throws IOException{
        var rows=storage(root).read(CENTER).entities();check(rows.size()==1,"resident row missing");
        var f=rows.getFirst().children();
        check(new ShortTag((short)age).equals(f.get("Age")),"item age "+f.get("Age")+" expected "+age);
        check(new ShortTag((short)pickup).equals(f.get("PickupDelay")),"pickup "+f.get("PickupDelay")+" expected "+pickup);
        check(UUID.equals(f.get("UUID"))&&POS.equals(f.get("Pos"))&&ITEM.equals(f.get("Item")),"resident identity or stack changed");
    }
    private static TicketedStockWorld.MultiDimension world(SavedWorldStart save,Path assets)throws IOException{
        var generator=save.stockGeneration("minecraft:overworld",SurfaceAssets.open(assets.resolve("surface.json.gz")),
                CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
        return new TicketedStockWorld.MultiDimension(save,List.of(new TicketedStockWorld.Spec(generator,SavedChunkTicks.stockOwner(),
                unused->TicketedStockWorld.MultiDimension.headlessHooks(),2,2,1,1,()->false,time->{})));
    }
    private static void await(TicketedStockWorld.MultiDimension world,TicketedStockWorld.MultiDimension.ManagedHeadless handle)throws Exception{
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(120);
        while(!handle.ready()){check(System.nanoTime()-deadline<0,"entity listing wait exceeded");world.tick();Thread.sleep(2);}
    }
    public static void main(String[] args)throws Exception{
        Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("managed-resident-runtime"),root=tmp.resolve("world"),journal=tmp.resolve("journal");
        try{
            StockWorldInitializer.createFlat(root,assets,77);
            try(var save=SavedWorldStart.open(root)){save.createManagedRealm("local",NAME,DESCRIPTOR,assets);}
            check(storage(root).initializeIfAbsent(CENTER,List.of(item()),1,()->{}),"fixture physical source not published");
            row(root,100,80);
            // Production CLI must physically complete the 25 real FULL
            // dependencies before the graph admits the entity listing.
            check(ServerMain.run(new String[]{"--run-managed-world",root.toString(),NAME,TYPE,GEN,"5",assets.toString(),"100","100",journal.toString(),"5"})==0,"resident actual CLI");
            row(root,105,75);
            try(var file=AnvilRegionFile.openReadOnly(root.resolve("dimensions/local/resident/region"),3,3)){
                for(int z=-2;z<=2;z++)for(int x=-2;x<=2;x++)
                    check(ChunkNbtDocument.read(file.read(new ChunkPos(100+x,100+z)).orElseThrow()).status().orElseThrow().equals("minecraft:full"),"missing physical entity halo");
            }
            for(var image:OfflineWorldRecovery.journals(journal).values())check(RescueJournalFrames.read(image).batches().isEmpty(),"resident journal not retired");
            // Interrupted sidecar checkpoint after genuine more body ticks.
            // Physical image stays at 105 until same cold named journal recovers.
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal,true);
                var world=world(save,assets);
                var handle=world.openManaged(lease)){
                await(world,handle);
                for(int i=0;i<3;i++)handle.residentTick();
                lease.residentWitness(()->{throw new IOException("controlled resident journal cut");});
            }catch(IOException expected){
                check(expected.toString().contains("controlled resident journal cut")||expected.toString().contains("retained"),expected.toString());
            }
            row(root,105,75);
            int records=0;
            for(var image:OfflineWorldRecovery.journals(journal).values())for(var b:RescueJournalFrames.read(image).batches())for(var r:b.records()){
                check(r.key().contains("/entities/"),"unexpected terrain replay after already generated halo");records++;
            }
            check(records==1,"actual resident journal cut missing");
            try(var save=SavedWorldStart.open(root);
                var lease=save.openManagedRuntime("local",NAME,DESCRIPTOR,assets,CENTER,journal,true);
                var world=world(save,assets);
                var handle=world.openManaged(lease)){
                row(root,108,72);await(world,handle);handle.residentTick();
            }
            row(root,109,71);
            try(var save=SavedWorldStart.open(root)){check(save.commandSeed()==77&&save.metadata().time()==0,"root clock or seed changed by private resident");}
            System.out.println("managed resident: 25 actual FULL halo, native entity-list holder, 9 live item ticks with exact age/pickup and row identity, durable entity journal fault cut and cold recovery; root clock unchanged");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
