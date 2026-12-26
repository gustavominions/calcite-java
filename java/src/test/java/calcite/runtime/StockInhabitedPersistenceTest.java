package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.*;
import calcite.game.ScheduledBlockTicks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class StockInhabitedPersistenceTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos A=new ChunkPos(0,0),B=new ChunkPos(1,0);
    private static long age(ChunkNbtDocument doc){return ((LongTag)doc.tag().children().get("InhabitedTime")).value();}
    private static ChunkNbtDocument disk(Path root,ChunkPos at)throws IOException{
        try(var f=AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ())){
            return ChunkNbtDocument.readFrom(f,at).orElseThrow();
        }
    }
    private static void seed(Path root,ChunkPos at,long age)throws IOException{
        try(var f=AnvilRegionFile.open(root.resolve("dimensions/minecraft/overworld/region"),at.regionX(),at.regionZ(),false)){
            var doc=ChunkNbtDocument.readFrom(f,at).orElseThrow();var fields=new LinkedHashMap<>(doc.tag().children());
            fields.put("InhabitedTime",new LongTag(age));doc.withTag(new CompoundTag(fields)).writeTo(f,AnvilCompression.DEFLATE,1);
        }
    }
    private static void load(TicketedStockLevel level)throws Exception{
        level.restoreTickets(List.of(new TicketSavedData.Restored(A,new Ticket(Type.ENDER_PEARL,31))));
        for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
        level.promoteWaitingBodies();level.settleBetweenTicks();
        assert level.blocksTicking(A)&&level.blocksTicking(B);
        assert !level.entitiesTicking(B):"second body is level32; inhabited must not require entity ticking";
    }
    private static void expire(TicketedStockLevel level){
        for(int i=0;i<=Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
        assert !level.available(A)&&!level.available(B);
    }
    private static TicketedStockLevel.InhabitedCut cut(TicketedStockLevel level,ChunkPos... pos){
        return level.inhabitCut(new TicketedStockLevel.SpawnCandidates(289,List.of(pos)));
    }
    private static void add(TicketedStockLevel level,ChunkPos... pos)throws IOException{
        var cut=cut(level,pos);for(var p:pos)cut.accept(p);cut.finish();
    }
    private static void failures()throws Exception{
        var disk=new LinkedHashMap<ChunkPos,ChunkNbtDocument>();var writes=new LinkedHashMap<ChunkPos,Integer>();var fail=new HashSet<ChunkPos>();
        var source=new TicketedStockChunks.Storage(){
            public Optional<FreshStockLighting.Full> load(ChunkPos at)throws IOException{
                var doc=disk.get(at);if(doc==null){
                    doc=ChunkNbtDocument.createFull(at,-4);var fields=new LinkedHashMap<>(doc.tag().children());
                    fields.put("isLightOn",new ByteTag((byte)1));doc=ChunkNbtDocument.read(doc.withTag(new CompoundTag(fields)).bytes());disk.put(at,doc);
                }
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),new SavedChunkTicks.Queues(List.of(),List.of()),doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos at,FreshStockLighting.Generated data,java.util.concurrent.atomic.AtomicBoolean permit){throw new AssertionError("generated");}
            public void save(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after,java.util.concurrent.atomic.AtomicBoolean permit)throws IOException{
                assert permit.get();if(!Arrays.equals(disk.get(at).bytes(),before.bytes()))throw new IOException("stale durable baseline");
                if(age(before)!=age(after)&&fail.contains(at))throw new IOException("authored preflight");
                disk.put(at,ChunkNbtDocument.read(after.bytes()));if(age(before)!=age(after))writes.merge(at,1,Integer::sum);
            }
        };
        var level=TicketedStockReadinessTest.level(source);var tickets=List.of(new TicketSavedData.Restored(A,new Ticket(Type.ENDER_PEARL,31)));
        level.restoreTickets(tickets);for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);level.promoteWaitingBodies();level.settleBetweenTicks();
        add(level,A,B);fail.add(A);try{level.checkpointInhabited(7);throw new AssertionError("failed checkpoint accepted");}
        catch(IOException expected){assert expected.getMessage().equals("authored preflight");}
        assert age(disk.get(A))==0&&age(disk.get(B))==1&&level.inhabitedTime(A).orElseThrow()==1;
        assert writes.getOrDefault(A,0)==0&&writes.get(B)==1;
        fail.clear();level.checkpointInhabited(8);
        assert age(disk.get(A))==1&&age(disk.get(B))==1&&writes.get(A)==1&&writes.get(B)==1;
        add(level,A);fail.add(A);try{expire(level);throw new AssertionError("failed retire accepted");}
        catch(UncheckedIOException expected){assert expected.getCause().getMessage().equals("authored preflight");}
        assert age(disk.get(A))==1;fail.clear();level.settleBetweenTicks();assert age(disk.get(A))==2&&writes.get(A)==2;
        level.restoreTickets(tickets);for(var at:level.fullDemand())if(!level.available(at))TicketedStockReadinessTest.install(level,at);
        level.promoteWaitingBodies();level.settleBetweenTicks();add(level,A,B);fail.add(A);
        try{level.close();throw new AssertionError("failed close accepted");}
        catch(UncheckedIOException expected){assert expected.getCause().getMessage().equals("authored preflight");}
        assert age(disk.get(A))==2&&age(disk.get(B))==2;
        try{level.inhabitedTime(A);throw new AssertionError("closed owner reusable");}catch(IllegalStateException expected){}
    }
    public static void main(String[] args)throws Exception{
        failures();
        Path scratch=Files.createTempDirectory("stock-inhabited-owner");
        Path root=Files.createDirectory(scratch.resolve("world"));
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);seed(root,A,10);seed(root,B,20);
            var ticks=SavedChunkTicks.stockOwner();
            var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),ticks,
                    at->{throw new AssertionError("unexpected generation "+at);},w->new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long time){}
                    },2,2,true,1,1,()->true,t->{});
            var logs=Files.createDirectory(scratch.resolve("journals"));
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                var level=owner.level(DIM);load(level);owner.simulation(DIM).bindRandomTicks(()->0,new Random(42));owner.tick();
                byte[] initialA=disk(root,A).bytes(),initialB=disk(root,B).bytes();
                var first=cut(level,B,A);first.accept(B);
                try{first.accept(B);throw new AssertionError("duplicate inhabited callback");}catch(IOException expected){}
                first.accept(A);first.finish();
                add(level,A);add(level,A);
                assert level.inhabitedTime(A).orElseThrow()==13&&level.inhabitedTime(B).orElseThrow()==21;
                assert age(level.full(A).orElseThrow().document())==10&&age(level.fullSnapshot(A).orElseThrow())==13;
                assert Arrays.equals(initialA,disk(root,A).bytes())&&Arrays.equals(initialB,disk(root,B).bytes()):"inhabit did disk IO";
                var source=level.full(A).orElseThrow();var fields=new LinkedHashMap<>(source.document().tag().children());
                fields.put("InhabitedTime",new LongTag(-999));fields.put("LastUpdate",new LongTag(owner.gameTime()));
                level.save(A,new FreshStockLighting.Full(source.packet(),source.ticks(),source.document().withTag(new CompoundTag(fields))));
                assert age(disk(root,A))==13&&age(disk(root,B))==20;
                source=level.full(A).orElseThrow();fields=new LinkedHashMap<>(source.document().tag().children());fields.put("InhabitedTime",new LongTag(10));
                level.save(A,new FreshStockLighting.Full(source.packet(),source.ticks(),source.document().withTag(new CompoundTag(fields))));
                assert age(disk(root,A))==13;
                owner.checkpointChunks();
                assert age(disk(root,A))==13&&age(disk(root,B))==21;
                assert ((LongTag)disk(root,B).tag().children().get("LastUpdate")).value()==owner.gameTime();
                add(level,A,B);var stale=cut(level,A);expire(level);owner.tick();
                assert age(disk(root,A))==14&&age(disk(root,B))==22;
                load(level);try{stale.accept(A);throw new AssertionError("stale holder accepted");}catch(IOException expected){}
                assert level.inhabitedTime(A).orElseThrow()==14;
                add(level,B);add(level,B);add(level,A);
                owner.checkpointChunks(); // B, then A: capture both exact disk images under one region header.
                assert age(disk(root,B))==24&&age(disk(root,A))==15;
                StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(disk(root,B),disk(root,A)));
                expire(level);assert age(disk(root,B))==24&&age(disk(root,A))==15;
                load(level);add(level,A);assert age(disk(root,A))==15&&level.inhabitedTime(A).orElseThrow()==16;
            }
            assert age(disk(root,A))==16&&age(disk(root,B))==24;
            try(var save=SavedWorldStart.open(root);var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                load(owner.level(DIM));assert owner.level(DIM).inhabitedTime(A).orElseThrow()==16&&owner.level(DIM).inhabitedTime(B).orElseThrow()==24;
            }
        }finally{try(var walk=Files.walk(scratch)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("Physical InhabitedTime: independent increments, no per-turn write, live snapshot/durable baseline, merge/stale CAS, empty-queue checkpoint, pinned/unpinned retire, close/reopen and injected failures");
    }
}
