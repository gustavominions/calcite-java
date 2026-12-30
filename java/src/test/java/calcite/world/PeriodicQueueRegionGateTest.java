package calcite.world;

import calcite.game.BlockPos;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.runtime.TicketedStockChunks.Storage.SaveRequest;
import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Real physical region gate refuses noncanonical/supplementary queue data
 * and unsupported body mutations before the selected periodic owner writes. */
public final class PeriodicQueueRegionGateTest {
    static final String DIM="minecraft:overworld";
    static final ChunkPos A=new ChunkPos(4,4),B=new ChunkPos(5,4);
    static final SavedChunkTicks CODEC=SavedChunkTicks.stockOwner();
    static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static ChunkNbtDocument row(ChunkPos at){
        var doc=ChunkNbtDocument.createFull(at,-4);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));tags.put("InhabitedTime",new LongTag(5));
        tags.putAll(CODEC.pack(12,new SavedChunkTicks.Queues(List.of(),List.of())).children());
        return doc.withTag(new CompoundTag(tags));
    }
    static ChunkNbtDocument changed(ChunkNbtDocument doc){
        var at=doc.position();var tags=new LinkedHashMap<>(doc.tag().children());
        tags.putAll(CODEC.pack(20,new SavedChunkTicks.Queues(List.of(),List.of(
                new Saved(1,new BlockPos(at.x()*16+1,64,at.z()*16+1),100,0)))).children());
        return doc.withTag(new CompoundTag(tags));
    }
    static void put(Path folder,ChunkNbtDocument doc)throws Exception{
        try(var f=AnvilRegionFile.open(folder,doc.position().regionX(),doc.position().regionZ(),true)){
            doc.writeTo(f,AnvilCompression.DEFLATE,1);
        }
    }
    static byte[] read(Path folder,ChunkPos at)throws Exception{
        try(var f=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return f.read(at).orElseThrow();}
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("periodic-queue-gate");
        try{
            SavedWorldStartTest.setUp(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            var a=row(A);var b=row(B);put(folder,a);put(folder,b);
            try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(root)){
                owner.enableTicketedBootstrap();
                var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
                var store=owner.openStockChunkStorage(DIM,(CompoundTag)doc.children().get("data"),CODEC,FreshStockLighting::project);
                var aa=store.load(A).orElseThrow().document();var bb=store.load(B).orElseThrow().document();
                var nextA=changed(aa);var nextB=changed(bb);
                var bad=new LinkedHashMap<>(nextB.tag().children());
                var q=(ListTag)bad.get("fluid_ticks");var tick=new LinkedHashMap<>(((CompoundTag)q.elements().getFirst()).children());
                tick.put("fixture:extra",new IntTag(172));bad.put("fluid_ticks",new ListTag(10,List.of(new CompoundTag(tick))));
                var badB=nextB.withTag(new CompoundTag(bad));var permit=new AtomicBoolean(true);
                var oldA=read(folder,A);var oldB=read(folder,B);
                check(!store.savePeriodicQueueRegion(List.of(new SaveRequest(A,aa,nextA,permit),new SaveRequest(B,bb,badB,permit))),"unknown tick row admitted");
                check(Arrays.equals(oldA,read(folder,A))&&Arrays.equals(oldB,read(folder,B)),"refused physical prefix");
                bad.put("fluid_ticks",q);bad.put("fixture:new",new IntTag(55));
                check(!store.savePeriodicQueueRegion(List.of(new SaveRequest(A,aa,nextA,permit),
                        new SaveRequest(B,bb,nextB.withTag(new CompoundTag(bad)),permit))),"other root field admitted");
                check(!store.saveOrdinaryRegion(List.of(new SaveRequest(A,aa,nextA,permit),new SaveRequest(B,bb,nextB,permit))),
                        "nonperiodic route broadened");
                check(store.savePeriodicQueueRegion(List.of(new SaveRequest(A,aa,nextA,permit),new SaveRequest(B,bb,nextB,permit))),"valid canonical owner refused");
                check(Arrays.equals(read(folder,A),nextA.bytes())&&Arrays.equals(read(folder,B),nextB.bytes()),"physical accepted body");
            }
            // A detached/custom names codec is not the live stock owner even
            // when the same physical registered rows can be decoded.
            try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(root)){
                owner.enableTicketedBootstrap();
                var doc=(CompoundTag)WorldTimeFiles.document(WorldTimeFiles.Image.capture(root.resolve("data/minecraft/world_gen_settings.dat"))).tag();
                var store=owner.openStockChunkStorage(DIM,(CompoundTag)doc.children().get("data"),
                        SavedChunkTicks.WORLDGEN,FreshStockLighting::project);
                check(!store.groupsPeriodicQueueRegion(),"detached codec offered ordinary periodic ownership");
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("physical canonical queue pass, two refusal shapes and unchanged nonperiodic gate");
    }
}
