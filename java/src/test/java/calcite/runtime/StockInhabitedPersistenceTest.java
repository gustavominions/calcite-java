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
    private static void asyncOwner()throws Exception{
        var scratch=Files.createTempDirectory("stock-inhabited-owner-pass");
        var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);seed(root,A,10);seed(root,B,20);
            var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                    at->{throw new AssertionError("unexpected generation "+at);},w->new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long time){}
                    },2,2,true,1,1,()->true,t->{});
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                var level=owner.level(DIM);load(level);var gates=new PhysicalRegionGate(save,root);
                add(level,B,A);long cutTime=owner.gameTime();
                try(var held=gates.hold()){
                    assert level.beginInhabitedCheckpoint(cutTime):"actual owner did not hand off captured region";
                    assert !level.pollInhabitedCheckpoint();
                    assert age(disk(root,A))==10&&age(disk(root,B))==20;
                    // The ordinary inhabited phase can accrue more work while
                    // another region holds physical I/O. No document/write lease
                    // is exposed, and no pending increment is acknowledged early.
                    add(level,A);add(level,A,B);level.settleBetweenTicks();
                    assert !level.pollInhabitedCheckpoint();
                    assert level.inhabitedTime(A).orElseThrow()==13&&level.inhabitedTime(B).orElseThrow()==22;
                    assert age(level.fullSnapshot(A).orElseThrow())==13;
                    assert level.full(new ChunkPos(0,1)).isPresent(); // disjoint holder
                    assert age(disk(root,A))==10&&age(disk(root,B))==20;
                }
                long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                while(!level.pollInhabitedCheckpoint()&&System.nanoTime()<until)Thread.sleep(1);
                assert level.pollInhabitedCheckpoint();
                assert age(disk(root,A))==11&&age(disk(root,B))==21;
                assert ((LongTag)disk(root,A).tag().children().get("LastUpdate")).value()==cutTime;
                assert level.inhabitedTime(A).orElseThrow()==13&&level.inhabitedTime(B).orElseThrow()==22;
                StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(disk(root,B),disk(root,A)));
                // The blocking checkpoint must persist only the post-capture
                // increment, not the earlier accepted delta twice.
                level.checkpointInhabited(cutTime);
                assert age(disk(root,A))==13&&age(disk(root,B))==22;
                StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(disk(root,A),disk(root,B)));

                // Clean physical CAS refusal: the worker may not accept a
                // stale baseline even if its holder has not moved meanwhile.
                add(level,A,B);byte[] changed;
                try(var held=gates.hold()){
                    assert level.beginInhabitedCheckpoint(cutTime);
                    var folder=root.resolve("dimensions/minecraft/overworld/region");
                    try(var region=AnvilRegionFile.open(folder,0,0,true)){
                        var doc=ChunkNbtDocument.readFrom(region,A).orElseThrow();
                        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("LastUpdate",new LongTag(cutTime+1));
                        changed=doc.withTag(new CompoundTag(tags)).bytes();
                        region.write(A,changed,AnvilCompression.DEFLATE,9);
                    }
                }
                until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                while(!level.pollInhabitedCheckpoint()&&System.nanoTime()<until)Thread.sleep(1);
                assert level.pollInhabitedCheckpoint();
                assert Arrays.equals(changed,disk(root,A).bytes())&&age(disk(root,B))==22;
                assert level.inhabitedTime(A).orElseThrow()==14&&level.inhabitedTime(B).orElseThrow()==23;
                // Restore the exact durable owned before-image then drain via
                // the ordinary path; the refused pass cleared neither delta.
                var folder=root.resolve("dimensions/minecraft/overworld/region");
                try(var region=AnvilRegionFile.open(folder,0,0,true)){
                    var doc=ChunkNbtDocument.readFrom(region,A).orElseThrow();
                    var tags=new LinkedHashMap<>(doc.tag().children());tags.put("LastUpdate",new LongTag(cutTime));
                    doc.withTag(new CompoundTag(tags)).writeTo(region,AnvilCompression.DEFLATE,9);
                }
                level.checkpointInhabited(cutTime);
                assert age(disk(root,A))==14&&age(disk(root,B))==23;
                add(level,B,A);
                try(var held=gates.hold()){
                    assert level.beginInhabitedCheckpoint(cutTime);
                    add(level,A);
                }
                // Retirement must drain the actual in-flight receipt before
                // withdrawing its permit and save any additional delta.
                expire(level);
                assert age(disk(root,A))==16&&age(disk(root,B))==24;
                load(level);add(level,A,B);
                var regionPath=root.resolve("dimensions/minecraft/overworld/region").resolve(A.regionFilename());
                var backup=regionPath.resolveSibling("held-original.mca");
                try{
                    try(var held=gates.hold()){
                        assert level.beginInhabitedCheckpoint(cutTime);
                        Files.move(regionPath,backup);
                    }
                    until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                    try{
                        while(!level.pollInhabitedCheckpoint()&&System.nanoTime()<until)Thread.sleep(1);
                        throw new AssertionError("missing physical region acknowledged");
                    }catch(java.io.IOException expected){}
                    assert Files.notExists(regionPath)&&level.inhabitedTime(A).orElseThrow()==17
                            &&level.inhabitedTime(B).orElseThrow()==25;
                }finally{if(Files.exists(backup))Files.move(backup,regionPath);}
                // The missing-file failure did not consume the owner's cut.
                // Close must wait for its resumed physical publication.
                try(var held=gates.hold()){
                    assert level.beginInhabitedCheckpoint(cutTime);
                }
            }
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                    var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                load(owner.level(DIM));
                assert owner.level(DIM).inhabitedTime(A).orElseThrow()==17&&owner.level(DIM).inhabitedTime(B).orElseThrow()==25 : owner.level(DIM).inhabitedTime(A)+ " " +owner.level(DIM).inhabitedTime(B);
            }
        }finally{try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("owned async inhabited: physical held capture, live accrual, clean stale/missing-region refusal retains both deltas, retirement, close and cold reopen");
    }
    private static void numericMetadata()throws Exception{
        var scratch=Files.createTempDirectory("stock-inhabited-numeric");
        var root=Files.createDirectory(scratch.resolve("world"));var logs=Files.createDirectory(scratch.resolve("logs"));
        try{
            SavedWorldStartTest.setUp(root);StockLocalBlockCommandOwnerTest.seed(root);
            var regionPath=root.resolve("dimensions/minecraft/overworld/region");
            try(var file=AnvilRegionFile.open(regionPath,0,0,true)){
                for(var row:Map.of(A,new FloatTag(-1.25f),B,new DoubleTag(-2.75)).entrySet()){
                    var doc=ChunkNbtDocument.readFrom(file,row.getKey()).orElseThrow();
                    var fields=new LinkedHashMap<>(doc.tag().children());fields.put("InhabitedTime",row.getValue());
                    doc.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,1);
                }
            }
            var spec=new TicketedStockWorld.Spec(DIM,StockLocalBlockCommandOwnerTest.settings(root),SavedChunkTicks.stockOwner(),
                    at->{throw new AssertionError("unexpected generation "+at);},w->new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){}
                        public void fluid(ScheduledBlockTicks.Owned t){}
                        public void save(BlockPos.ChunkPos pos,SavedChunkTicks.Queues queues,long time){}
                    },2,2,true,1,1,()->true,t->{});
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                    var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                var level=owner.level(DIM);load(level);
                assert level.inhabitedTime(A).orElseThrow()==-2&&level.inhabitedTime(B).orElseThrow()==-3;
                byte[] beforeA=disk(root,A).bytes(),beforeB=disk(root,B).bytes();
                add(level,B,A);
                assert age(level.fullSnapshot(A).orElseThrow())==-1&&age(level.fullSnapshot(B).orElseThrow())==-2;
                assert Arrays.equals(beforeA,disk(root,A).bytes())&&Arrays.equals(beforeB,disk(root,B).bytes());
                owner.checkpointChunks();
                assert age(disk(root,A))==-1&&age(disk(root,B))==-2;
                assert ((LongTag)disk(root,A).tag().children().get("LastUpdate")).value()==owner.gameTime();
                StockRegionPassTest.verifyCheckpoint(logs.resolve("journal-1.bin"),List.of(disk(root,B),disk(root,A)));
            }
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                    var owner=new TicketedStockWorld.MultiDimension(save,List.of(spec))){
                load(owner.level(DIM));assert owner.level(DIM).inhabitedTime(A).orElseThrow()==-1
                        &&owner.level(DIM).inhabitedTime(B).orElseThrow()==-2;
            }
        }finally{try(var walk=Files.walk(scratch)){for(var path:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}}
        System.out.println("actual Anvil numeric InhabitedTime: negative float/double floor, live delta, exact ordered journal and cold reopen");
    }

    public static void main(String[] args)throws Exception{
        failures();asyncOwner();numericMetadata();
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
