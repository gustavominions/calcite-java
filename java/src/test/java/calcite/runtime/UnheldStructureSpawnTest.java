package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.MovementShapeCatalog;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

public final class UnheldStructureSpawnTest {
    private static final ChunkPos WING=new ChunkPos(0,0),START=new ChunkPos(6,0);
    private static final String FORT="minecraft:fortress";

    public static void main(String[] args)throws Exception {
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)StandaloneSkip.missing("stock server bundle");
        var root=Files.createTempDirectory("calcite-unheld-start");
        try {
            SavedWorldStartTest.setUp(root);
            var region=root.resolve("dimensions/fixture/deep/region");
            var empty=new ChunkPos(7,0);var missing=new ChunkPos(8,0);var moved=new ChunkPos(10,0);var retro=new ChunkPos(11,0);var duplicate=new ChunkPos(12,0);
            var piece=new CompoundTag(Map.of("id",new StringTag("NeBCr"),
                    "BB",new IntArrayTag(new int[]{-16,0,-16,112,128,16}),"O",new IntTag(0),"GD",new IntTag(0)));
            var start=new CompoundTag(Map.of("id",new StringTag(FORT),"ChunkX",new IntTag(6),"ChunkZ",new IntTag(0),
                    "references",new IntTag(0),"Children",new ListTag(10,List.of(piece))));
            var starts=new CompoundTag(Map.of("starts",new CompoundTag(Map.of(FORT,start))));
            var references=new CompoundTag(Map.of("References",new CompoundTag(Map.of(FORT,new LongArrayTag(new long[]{START.pack()})))));
            var wing=ChunkNbtDocument.createFull(WING,0);var fields=new LinkedHashMap<>(wing.tag().children());
            fields.put("structures",references);fields.put("isLightOn",new ByteTag((byte)1));
            try(var file=AnvilRegionFile.open(region,0,0,false)){
                wing.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,77);
                writeProto(file,START,"minecraft:structure_starts",starts);
                writeProto(file,empty,"minecraft:empty",starts);
                writeProto(file,duplicate,"minecraft:structure_starts",
                        new CompoundTag(Map.of("starts",new CompoundTag(Map.of("fortress",start,FORT,start)))));
                var shifted=proto(new ChunkPos(36,0),"minecraft:terrain",starts);
                file.write(moved,shifted.bytes(),AnvilCompression.DEFLATE,77);
                var old=proto(retro,"minecraft:empty",starts);var oldFields=new LinkedHashMap<>(old.tag().children());
                oldFields.put("retrogen",new CompoundTag(Map.of("target_status",new StringTag("minecraft:full"),
                        "statuses_to_rerun",new ListTag(8,List.of()),"has_below_zero_retrogen",new ByteTag((byte)1))));
                old.withTag(new CompoundTag(oldFields)).writeTo(file,AnvilCompression.DEFLATE,77);
            }
            var names=new SavedChunkTicks.Names(){
                public int id(String s){throw new AssertionError(s);}
                public String name(int i){throw new AssertionError(i);}
            };
            var ticks=new SavedChunkTicks(names,names);
            try(var world=SavedWorldStart.open(root);var stream=new GZIPInputStream(
                    Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                var settings=(CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var storage=world.openStockChunkStorage("fixture:deep",(CompoundTag)settings.children().get("data"),ticks,FreshStockLighting::project);
                var pool=Executors.newSingleThreadExecutor();
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("unexpected generation "+p);},
                        pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    level.restoreTickets(List.of(new TicketSavedData.Restored(WING,new Ticket(Type.PREGEN,33))));
                    level.startWork(WING,true);
                    pool.submit(()->{}).get(10,TimeUnit.SECONDS);
                    level.startWork(WING,false);
                    if(!level.available(WING)||level.available(START))throw new AssertionError("fixture residency");
                    var path=region.resolve(WING.regionFilename());byte[] before=Files.readAllBytes(path);
                    var pos=new BlockPos(4,64,4);
                    if(!level.structureContains(pos,FORT,true,0)||level.structureContains(new BlockPos(4,129,4),FORT,true,0))
                        throw new AssertionError("unheld fortress geometry");
                    var spawns=StockSpawnSettings.load(Path.of(bundle));
                    var picker=new LiveNaturalSpawning(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,256),null,spawns);
                    var overrides=spawns.structures().get(FORT).get("monster").entries();
                    if(!picker.spawnEntries("minecraft:plains","monster",pos).equals(overrides))
                        throw new AssertionError("unheld fortress didn't override biome spawns");
                    if(storage.savedStarts(empty).isPresent()||storage.savedStarts(missing).isPresent())
                        throw new AssertionError("start returned from an empty status or missing slot");
                    if(storage.savedStarts(duplicate).isPresent())throw new AssertionError("duplicate start loaded");
                    for(var p:List.of(moved,retro))if(!storage.savedStarts(p).orElseThrow().contains(FORT,4,64,4,true))
                        throw new AssertionError("lost saved geometry after relocation or below-zero retrogen");
                    if(level.full(START).isPresent()||level.editable(START).isPresent()||!Arrays.equals(before,Files.readAllBytes(path)))
                        throw new AssertionError("start query promoted a holder or wrote the region");
                }finally{pool.shutdownNow();}
            }
            System.out.println("nonresident saved start: live fortress override, no FULL promotion or disk mutation");
        }finally{
            try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
    private static void writeProto(AnvilRegionFile file,ChunkPos pos,String status,CompoundTag structures)throws Exception{
        proto(pos,status,structures).writeTo(file,AnvilCompression.DEFLATE,77);
    }
    private static ChunkNbtDocument proto(ChunkPos pos,String status,CompoundTag structures){
        var doc=ChunkNbtDocument.createFull(pos,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("status",new StringTag(status));tags.put("structures",structures);
        return doc.withTag(new CompoundTag(tags));
    }
}
