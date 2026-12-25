package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.ScheduledBlockTicks;
import calcite.game.Vec3;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkNbtDocument;
import calcite.world.ChunkPacket;
import calcite.world.SavedChunkFeed;
import calcite.world.ChunkPos;
import calcite.world.FreshStockLighting;
import calcite.world.LevelData;
import calcite.world.SavedChunkTicks;
import calcite.world.SavedWorldClocks;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.zip.GZIPInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TicketedStockReadinessTest {
    private static final ChunkPos CENTER=new ChunkPos(0,0),VIEW_ONLY=new ChunkPos(40,-40);
    private static final SavedChunkTicks.Queues EMPTY=new SavedChunkTicks.Queues(List.of(),List.of());
    private static final SavedChunkTicks.Names NAMES=new SavedChunkTicks.Names() {
        public String name(int kind){return "minecraft:air";}
        public int id(String name){return 0;}
    };

    public static void main(String[] args)throws Exception {
        if(args.length==1&&args[0].equals("--portal-file")){
            portalTimersStayExpiredOnDisk();
            newPortalTicketsPersistFromAbsent();
            System.out.println("Stock portal timers: physical checkpoint, new portals, native empty data, expiry, reopen and refused input");
            return;
        }
        blockAndEntityPhasesNeedSeparateReadiness();
        bodyCompletionReleasesTheExistingDispatcher();
        residentPromotionsUseFullCompletionOrder();
        savedDelaysStartAtBlockBodyPreparation();
        tickingWithdrawalKeepsFullBody();
        fluidsRecheckAfterBlockCallbacks();
        preTicketScheduledCut();
        physicalPreTicketOwner();
        releaseUsesTheCurrentDimensionTime();
        closedQueuesAttemptIndependentColumns();
        portalTimersStayExpiredOnDisk();
        newPortalTicketsPersistFromAbsent();
        System.out.println("Stock readiness: owner promotion, view-only exclusion, dispatcher release and saved delays");
    }

    private static void blockAndEntityPhasesNeedSeparateReadiness()throws Exception {
        try(var level=level()) {
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31)),
                    new TicketSavedData.Restored(VIEW_ONLY,new Ticket(Type.PLAYER_LOADING,31))));
            var missingBlock=new ChunkPos(1,1);
            var missingEntity=new ChunkPos(2,2);
            for(var pos:level.fullDemand())if(!pos.equals(missingBlock)&&!pos.equals(missingEntity))install(level,pos);
            level.promoteWaitingBodies();
            assert level.available(CENTER)&&!level.blocksTicking(CENTER)&&!level.entitiesTicking(CENTER);
            assert level.available(VIEW_ONLY)&&!level.blocksTicking(VIEW_ONLY)&&!level.entitiesTicking(VIEW_ONLY);
            install(level,missingBlock);
            level.promoteWaitingBodies();
            assert !level.blocksTicking(CENTER);
            level.settleBetweenTicks();
            assert level.blocksTicking(CENTER)&&!level.entitiesTicking(CENTER);
            install(level,missingEntity);
            level.promoteWaitingBodies();
            assert !level.entitiesTicking(CENTER);
            level.settleBetweenTicks();
            assert level.blocksTicking(CENTER)&&level.entitiesTicking(CENTER);
            assert level.blocksTicking(new ChunkPos(1,0))&&!level.entitiesTicking(new ChunkPos(1,0));
        }
    }

    private static void savedDelaysStartAtBlockBodyPreparation()throws Exception {
        var at=new BlockPos(0,64,0);
        var saved=new SavedChunkTicks.Queues(List.of(new ScheduledBlockTicks.Saved(1,at,3,0)),
                List.of(new ScheduledBlockTicks.Saved(2,at,3,0)));
        var seen=new ArrayList<String>();
        var hooks=new TicketedStockSimulation.Hooks() {
            public void block(ScheduledBlockTicks.Owned work){seen.add("block:"+work.tick().trigger());}
            public void fluid(ScheduledBlockTicks.Owned work){seen.add("fluid:"+work.tick().trigger());}
            public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){}
            public void beforeUnpack(BlockPos.ChunkPos chunk){if(chunk.equals(at.chunk()))seen.add("prepared");}
        };
        try(var level=level(saved);var simulation=new TicketedStockSimulation(level,
                LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)) {
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            install(level,CENTER);
            simulation.tickAt(true,2,0);
            assert seen.isEmpty();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)if(x!=0||z!=0)install(level,new ChunkPos(x,z));
            simulation.tickAt(true,20,0);
            assert seen.isEmpty();
            level.settleBetweenTicks();
            simulation.tickAt(true,21,0);
            simulation.tickAt(true,23,0);
            assert seen.equals(List.of("prepared")):seen;
            simulation.tickAt(true,24,0);
            assert seen.equals(List.of("prepared","block:24","fluid:24")):seen;
        }
    }

    private static void tickingWithdrawalKeepsFullBody()throws Exception {
        try(var level=level()) {
            var full=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)full.add(new TicketSavedData.Restored(
                    new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            level.restoreTickets(full);
            for(var at:full)install(level,at.position());
            var ticking=new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32));
            level.restoreTickets(List.of(ticking));
            var initial=level.blockBodies().get(CENTER);
            assert initial!=null&&level.blocksTicking(CENTER);
            for(int i=0;i<=Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
            assert level.available(CENTER)&&!level.blocksTicking(CENTER)&&!level.blockBodies().containsKey(CENTER);
            level.restoreTickets(List.of(ticking));
            assert level.blocksTicking(CENTER)&&!initial.equals(level.blockBodies().get(CENTER));
        }
    }

    private static void preTicketScheduledCut()throws Exception {
        var pos=new BlockPos(0,64,0);
        var saved=new SavedChunkTicks.Queues(List.of(new ScheduledBlockTicks.Saved(1,pos,0,0)),List.of(new ScheduledBlockTicks.Saved(2,pos,0,0)));
        for(boolean fresh:List.of(false,true))try(var level=level(saved)){
            var all=new ArrayList<TicketSavedData.Restored>();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)all.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
            all.add(new TicketSavedData.Restored(CENTER,new Ticket(fresh?Type.FORCED:Type.ENDER_PEARL,32)));
            level.restoreTickets(all);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var at=new ChunkPos(x,z);if(!fresh||!at.equals(CENTER))install(level,at);
            }
            if(fresh){assert level.startWork(CENTER,true);assert !level.available(CENTER);}
            level.settleBetweenTicks();
            if(!fresh)for(int n=0;n<Type.ENDER_PEARL.timeout;n++)level.ageTickets(true);
            assert level.blocksTicking(CENTER)==!fresh;
            var trace=new ArrayList<String>();
            var hooks=new TicketedStockSimulation.Hooks(){
                public void beforeUnpack(BlockPos.ChunkPos at){if(at.equals(pos.chunk()))trace.add("unpack");}
                public void block(ScheduledBlockTicks.Owned t){assert level.blocksTicking(CENTER);trace.add("b:"+t.tick().trigger());}
                public void fluid(ScheduledBlockTicks.Owned t){assert level.blocksTicking(CENTER);trace.add("f:"+t.tick().trigger());}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues q,long time){}
            };
            try(var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),hooks)){
                sim.bindRandomTicks(()->0,new java.util.Random(42));
                var turn=sim.prepareBeforeTickets(true,100);
                if(fresh)assert !level.available(CENTER);
                sim.drainScheduled(turn);
                assert trace.equals(fresh?List.of():List.of("unpack","b:100","f:100")):trace;
                try{sim.runWeather(turn);throw new AssertionError("premature phase");}catch(IllegalStateException expected){}
                sim.advanceChunkPhase(turn,0);
                assert level.available(CENTER)&&level.blocksTicking(CENTER)==fresh;
                assert trace.equals(fresh?List.of("unpack"):List.of("unpack","b:100","f:100")):trace;
                try{sim.advanceChunkPhase(turn,0);throw new AssertionError("duplicate ticket phase");}catch(IllegalStateException expected){}
                try{sim.runBlockEntities(turn);throw new AssertionError("early block entities");}catch(IllegalStateException expected){}
                try{sim.runOwnerBodies(turn,()->{});throw new AssertionError("early owner bodies");}catch(IllegalStateException expected){}
                sim.runNaturalSpawn(turn,r->{});
                sim.runWeather(turn);
                try{sim.runBlockEntities(turn);throw new AssertionError("block entities before residents");}catch(IllegalStateException expected){}
                sim.runOwnerBodies(turn,()->{});
                try{sim.runOwnerBodies(turn,()->{});throw new AssertionError("duplicate owner bodies");}catch(IllegalStateException expected){}
                sim.runBlockEntities(turn);sim.finishTurn(turn);
                var next=sim.prepareBeforeTickets(true,101);sim.drainScheduled(next);sim.advanceChunkPhase(next,0);sim.runNaturalSpawn(next,r->{});sim.runWeather(next);sim.runOwnerBodies(next,()->{});sim.runBlockEntities(next);sim.finishTurn(next);
                assert trace.equals(List.of("unpack","b:100","f:100")):trace;
            }
        }
    }

    private static void physicalPreTicketOwner()throws Exception{
        Path root=Files.createTempDirectory("pre-ticket-owner");
        try{
            SavedWorldStartTest.setUp(root);
            StockLocalBlockCommandOwnerTest.seed(root);
            var ticks=SavedChunkTicks.stockOwner();
            var normal=new AtomicBoolean(false);
            var trace=new ArrayList<String>();
            var spec=new TicketedStockWorld.Spec("minecraft:overworld",StockLocalBlockCommandOwnerTest.settings(root),ticks,
                    at->{throw new AssertionError("unexpected generation "+at);},
                    owner->new TicketedStockSimulation.Hooks(){
                        public void block(ScheduledBlockTicks.Owned t){assert owner.level().blocksTicking(CENTER);trace.add("block");}
                        public void fluid(ScheduledBlockTicks.Owned t){assert owner.level().blocksTicking(CENTER);trace.add("fluid");}
                        public void save(BlockPos.ChunkPos p,SavedChunkTicks.Queues q,long time)throws IOException{
                            var at=new ChunkPos(p.x(),p.z());
                            var source=owner.level().full(at).orElseThrow();
                            var fields=new java.util.LinkedHashMap<>(source.document().tag().children());
                            fields.putAll(ticks.pack(time,q).children());
                            owner.level().save(at,new FreshStockLighting.Full(source.packet(),q,source.document().withTag(new CompoundTag(fields))));
                        }
                    },2,2,true,1,1,normal::get,t->{});
            int kind=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var later=new BlockPos(1,64,0);
            try(var save=SavedWorldStart.open(root);var world=new TicketedStockWorld(save,spec)){
                var level=world.level();
                var all=new ArrayList<TicketSavedData.Restored>();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)all.add(new TicketSavedData.Restored(new ChunkPos(x,z),new Ticket(Type.PREGEN,33)));
                all.add(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32)));
                level.restoreTickets(all);
                for(var at:level.fullDemand())StockLocalBlockCommandOwnerTest.load(level,at);
                level.settleBetweenTicks();
                for(int n=0;n<Type.ENDER_PEARL.timeout;n++)level.ageTickets(true);
                assert level.blocksTicking(CENTER);
                var sim=world.simulation();
                sim.bindRandomTicks(()->0,new java.util.Random(32));
                world.tick();
                assert level.blocksTicking(CENTER)&&trace.isEmpty();
                long due=world.gameTime()+1;
                assert sim.scheduleBlock(new ScheduledBlockTicks.Tick(kind,new BlockPos(0,64,0),due,0,1));
                assert sim.scheduleFluid(new ScheduledBlockTicks.Tick(1,new BlockPos(0,64,0),due,0,2));
                assert sim.scheduleBlock(new ScheduledBlockTicks.Tick(kind,later,due+5,0,3));
                world.tick();
                assert level.blocksTicking(CENTER)&&trace.isEmpty();
                normal.set(true);world.tick();
                assert trace.equals(List.of("block","fluid")):trace;
                assert world.gameTime()==due&&level.available(CENTER)&&!level.blocksTicking(CENTER);
            }
            try(var file=calcite.world.AnvilRegionFile.openReadOnly(root.resolve("dimensions/minecraft/overworld/region"),0,0)){
                var queues=ticks.read(CENTER,ChunkNbtDocument.readFrom(file,CENTER).orElseThrow().tag());
                assert queues.blocks().equals(List.of(new ScheduledBlockTicks.Saved(kind,later,5,0))):queues;
                assert queues.fluids().isEmpty():queues;
            }
        }finally{try(var walk=Files.walk(root)){for(var f:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }

    private static void fluidsRecheckAfterBlockCallbacks()throws Exception {
        try(var level=level()) {
            var full=new ArrayList<TicketSavedData.Restored>();
            for(var center:List.of(CENTER,VIEW_ONLY))
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                    full.add(new TicketSavedData.Restored(new ChunkPos(center.x()+x,center.z()+z),
                            new Ticket(Type.PREGEN,33)));
            level.restoreTickets(full);
            for(var at:full)install(level,at.position());
            var pearl=new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,32));
            var forced=new TicketSavedData.Restored(VIEW_ONLY,new Ticket(Type.FORCED,32));
            level.restoreTickets(List.of(pearl,forced));
            for(int i=0;i<Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
            assert level.blocksTicking(CENTER)&&level.blocksTicking(VIEW_ONLY);
            var ran=new ArrayList<BlockPos.ChunkPos>();
            try(var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks() {
                public void block(ScheduledBlockTicks.Owned work){level.ageTickets(true);}
                public void fluid(ScheduledBlockTicks.Owned work){ran.add(work.chunk());}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){}
            })) {
                var center=new BlockPos(0,64,0);
                var other=new BlockPos(VIEW_ONLY.x()*16,64,VIEW_ONLY.z()*16);
                simulation.tickAt(true,1,0);
                assert simulation.scheduleBlock(new ScheduledBlockTicks.Tick(1,center,2,0,1));
                assert simulation.scheduleFluid(new ScheduledBlockTicks.Tick(2,center,2,0,2));
                assert simulation.scheduleFluid(new ScheduledBlockTicks.Tick(2,other,2,0,3));
                simulation.tickAt(true,2,0);
                assert level.available(CENTER)&&!level.blocksTicking(CENTER);
                assert ran.equals(List.of(other.chunk())):ran;
                level.restoreTickets(List.of(pearl));
                simulation.tickAt(true,3,0);
                assert ran.equals(List.of(other.chunk(),center.chunk())):ran;
            }
        }
    }

    private static void releaseUsesTheCurrentDimensionTime()throws Exception {
        var pos=new BlockPos(0,64,0);
        var saves=new ArrayList<List<Long>>();
        try(var level=level();var simulation=new TicketedStockSimulation(level,
                LevelData.parse(new CompoundTag(Map.of())),SavedWorldClocks.load(Optional.empty()),
                new TicketedStockSimulation.Hooks() {
                    public void block(ScheduledBlockTicks.Owned tick){throw new AssertionError("block not due");}
                    public void fluid(ScheduledBlockTicks.Owned tick){throw new AssertionError("fluid not due");}
                    public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time){
                        assert at.equals(pos.chunk());
                        saves.add(List.of(time,(long)queues.blocks().getFirst().delay(),
                                (long)queues.fluids().getFirst().delay()));
                    }
                })) {
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.ENDER_PEARL,33))));
            install(level,CENTER);
            simulation.tickAt(true,50,0);
            assert simulation.scheduleBlock(new ScheduledBlockTicks.Tick(1,pos,110,0,0));
            assert simulation.scheduleFluid(new ScheduledBlockTicks.Tick(2,pos,115,0,1));
            for(int i=0;i<=Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
            simulation.tickAt(true,100,0);
            assert saves.equals(List.of(List.of(100L,10L,15L))):saves;
        }
    }

    private static void closedQueuesAttemptIndependentColumns()throws Exception {
        try(var level=level()) {
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.PREGEN,33)),
                    new TicketSavedData.Restored(VIEW_ONLY,new Ticket(Type.PREGEN,33))));
            install(level,CENTER);
            install(level,VIEW_ONLY);
            var tried=new ArrayList<BlockPos.ChunkPos>();
            var failure=new IOException("first queue save failed");
            var simulation=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks() {
                public void block(ScheduledBlockTicks.Owned work){}
                public void fluid(ScheduledBlockTicks.Owned work){}
                public void save(BlockPos.ChunkPos at,SavedChunkTicks.Queues queues,long time)throws IOException {
                    tried.add(at);
                    if(tried.size()==1)throw failure;
                }
            });
            simulation.tickAt(true,10,0);
            try{simulation.close();throw new AssertionError("lost the failed queue save");}
            catch(IOException expected){assert expected==failure;}
            assert Set.copyOf(tried).equals(Set.of(new BlockPos.ChunkPos(CENTER.x(),CENTER.z()),
                    new BlockPos.ChunkPos(VIEW_ONLY.x(),VIEW_ONLY.z()))):tried;
        }
    }

    private static void bodyCompletionReleasesTheExistingDispatcher()throws Exception {
        try(var level=level()) {
            var zero=new Vec3(0,0,0);
            var pos=new Vec3(8,64,8);
            var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
            level.enter(7,new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                    AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false));
            level.settleBetweenTicks();
            var wave=Set.copyOf(level.fullDemand());
            assert wave.contains(CENTER);
            for(var chunk:wave)install(level,chunk);
            level.promoteWaitingBodies();
            assert Set.copyOf(level.fullDemand()).equals(wave);
            level.settleBetweenTicks();
            assert level.fullDemand().stream().anyMatch(next->!wave.contains(next));
        }
    }

    private static void residentPromotionsUseFullCompletionOrder()throws Exception {
        try(var level=level()) {
            var later=new ChunkPos(1,0);
            var last=new ChunkPos(0,-2);
            var pearl=new TicketSavedData.Restored(later,new Ticket(Type.ENDER_PEARL,31));
            level.restoreTickets(List.of(new TicketSavedData.Restored(CENTER,new Ticket(Type.FORCED,31))));
            level.restoreTickets(List.of(pearl));
            for(var at:level.fullDemand())if(!at.equals(last))install(level,at);
            level.promoteWaitingBodies();
            assert level.entityTickingColumns().isEmpty();
            install(level,last);
            level.promoteWaitingBodies();
            assert level.entityTickingColumns().isEmpty();
            level.settleBetweenTicks();
            assert level.entityTickingColumns().equals(List.of(later,CENTER)):level.entityTickingColumns();
            var old=level.entityListing();

            for(int i=0;i<=Type.ENDER_PEARL.timeout;i++)level.ageTickets(true);
            assert level.available(later)&&level.entityTickingColumns().equals(List.of(CENTER));
            level.restoreTickets(List.of(pearl));
            for(var at:level.fullDemand())if(!level.available(at))install(level,at);
            level.promoteWaitingBodies();
            level.settleBetweenTicks();
            assert level.entityTickingColumns().equals(List.of(CENTER,later)):level.entityTickingColumns();
            assert level.entityListing().get(CENTER).equals(old.get(CENTER));
            assert level.entityListing().get(later)>old.get(later);
        }
    }

    private static void portalTimersStayExpiredOnDisk()throws Exception {
        Path root=Files.createTempDirectory("calcite-stock-portal-ticket");
        try {
            SavedWorldStartTest.setUp(root);
            Path folder=Files.createDirectories(root.resolve("dimensions/fixture/deep/data/minecraft"));
            Path path=folder.resolve("chunk_tickets.dat");
            var portal=ticket("minecraft:portal",30,CENTER,new LongTag(1));
            var forced=ticket("minecraft:forced",31,VIEW_ONLY,null);
            byte[] initial=writeTickets(path,List.of(portal,forced));
            try(var world=SavedWorldStart.open(root);var level=level()){
                openTicketStorage(root,world);
                var input=world.prepareStockChunkTickets("fixture:deep");
                var loaded=TicketSavedData.stockTickets(input.data());
                level.restoreTickets(loaded.tickets());
                var writer=TicketSavedData.portalSave(input,loaded).orElseThrow();
                level.ageTickets(false);
                writer.checkpoint(level.portalTicketTimers());
                assert Arrays.equals(Files.readAllBytes(path),initial);
                install(level,CENTER);
                level.ageTickets(true);
                writer.checkpoint(level.portalTicketTimers());
                var next=world.stockChunkTickets("fixture:deep");
                assert next.children().get("tickets").equals(new ListTag(10,List.of(
                        ticket("minecraft:portal",30,CENTER,null),forced))):next;
                level.ageTickets(true);
                writer.checkpoint(level.portalTicketTimers());
            }
            try(var world=SavedWorldStart.open(root)){
                openTicketStorage(root,world);
                var data=world.stockChunkTickets("fixture:deep");
                assert data.children().get("tickets").equals(new ListTag(10,List.of(forced))):data;
                assert data.children().get("extra").equals(new StringTag("kept"));
                var loaded=TicketSavedData.stockTickets(data);
                assert loaded.tickets().equals(List.of(new TicketSavedData.Restored(VIEW_ONLY,new Ticket(Type.FORCED,31))));
            }

            var unknown=ticket("test:unknown",31,VIEW_ONLY,null);
            byte[] unresolved=writeTickets(path,List.of(portal,unknown));
            try(var world=SavedWorldStart.open(root)){
                openTicketStorage(root,world);
                var input=world.prepareStockChunkTickets("fixture:deep");
                assert TicketSavedData.portalSave(input,TicketSavedData.stockTickets(input.data())).isEmpty();
                assert Arrays.equals(unresolved,Files.readAllBytes(path));
            }
            byte[] toProtect=writeTickets(path,List.of(portal,forced));
            try(var world=SavedWorldStart.open(root)){
                openTicketStorage(root,world);
                var input=world.prepareStockChunkTickets("fixture:deep");
                var writer=TicketSavedData.portalSave(input,TicketSavedData.stockTickets(input.data())).orElseThrow();
                Path target=Files.move(path,folder.resolve("outside.dat"));
                Files.createSymbolicLink(path,target);
                try{
                    writer.checkpoint(Map.of());
                    throw new AssertionError("ticket writer replaced a symbolic link");
                }catch(IOException expected){assert Files.isSymbolicLink(path);}
                assert Arrays.equals(toProtect,Files.readAllBytes(target));
            }
        }finally{
            try(var paths=Files.walk(root)){
                for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }

    private static void newPortalTicketsPersistFromAbsent()throws Exception {
        var scratch=Files.createTempDirectory("calcite-new-portal-checkpoint");
        try{
            var root=Files.createDirectory(scratch.resolve("world"));
            var logs=Files.createDirectory(scratch.resolve("journals"));
            SavedWorldStartTest.setUp(root);
            var path=root.resolve("dimensions/fixture/deep/data/minecraft/chunk_tickets.dat");
            var second=new ChunkPos(2,3);
            byte[] saved;
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var level=level()){
                openTicketStorage(root,world);
                var input=world.prepareStockChunkTickets("fixture:deep");
                var loaded=TicketSavedData.stockTickets(input.data());
                assert loaded.tickets().isEmpty()&&loaded.skipped()==0&&!Files.exists(path);
                var writer=TicketSavedData.portalSave(input,loaded).orElseThrow(
                        ()->new AssertionError("native absent ticket storage has no owner"));
                world.rescueTick(61);
                writer.checkpoint(level.portalTicketTimers());
                assert Files.isRegularFile(path)&&world.stockChunkTickets("fixture:deep").children().isEmpty();
                var empty=Files.readAllBytes(path);
                writer.checkpoint(level.portalTicketTimers());
                assert Arrays.equals(empty,Files.readAllBytes(path));
                level.portalTicket(CENTER);level.portalTicket(second);
                world.rescueTick(62);
                var timers=level.portalTicketTimers();
                assert timers.size()==2&&timers.values().stream().allMatch(v->v==300);
                writer.checkpoint(timers);
                var expected=timers.keySet().stream().map(ChunkPos::unpack)
                        .map(pos->(Tag)newPortal(pos)).toList();
                var data=world.stockChunkTickets("fixture:deep");
                assert data.children().get("tickets").equals(new ListTag(10,expected));
                var packed=new calcite.game.ChunkTickets((simulation,key,priority,decreased)->{});
                packed.add(CENTER.pack(),new Ticket(Type.PORTAL,30));
                packed.add(second.pack(),new Ticket(Type.PORTAL,30));
                assert Arrays.equals(NbtCodec.writeNetwork(packed.pack()),NbtCodec.writeNetwork(data));
                saved=Files.readAllBytes(path);
                writer.checkpoint(timers);
                assert Arrays.equals(saved,Files.readAllBytes(path));
                var excessive=new java.util.LinkedHashMap<Long,Long>();
                for(int i=0;i<257;i++)excessive.put(new ChunkPos(i,0).pack(),300L);
                try{writer.checkpoint(excessive);throw new AssertionError("unreloadable ticket count accepted");}
                catch(IOException expectedFailure){assert Arrays.equals(saved,Files.readAllBytes(path));}
            }
            // Only the journal survives the interrupted final file publication.
            Files.delete(path);
            try(var world=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var level=level()){
                openTicketStorage(root,world);
                assert Arrays.equals(saved,Files.readAllBytes(path));
                var input=world.prepareStockChunkTickets("fixture:deep");
                var loaded=TicketSavedData.stockTickets(input.data());
                level.restoreTickets(loaded.tickets());
                assert level.portalTicketTimers().equals(Map.of(CENTER.pack(),300L,second.pack(),300L));
                assert TicketSavedData.portalSave(input,loaded).isPresent();
            }
            var forced=ticket("minecraft:forced",31,VIEW_ONLY,null);
            byte[] forcedOnly=writeTickets(path,List.of(forced));
            try(var world=SavedWorldStart.open(root);var level=level()){
                openTicketStorage(root,world);
                var input=world.prepareStockChunkTickets("fixture:deep");
                var loaded=TicketSavedData.stockTickets(input.data());level.restoreTickets(loaded.tickets());
                var writer=TicketSavedData.portalSave(input,loaded).orElseThrow();
                writer.checkpoint(level.portalTicketTimers());
                assert Arrays.equals(forcedOnly,Files.readAllBytes(path));
                level.portalTicket(CENTER);
                writer.checkpoint(level.portalTicketTimers());
                var data=world.stockChunkTickets("fixture:deep");
                assert data.children().get("extra").equals(new StringTag("kept"));
                assert data.children().get("tickets").equals(new ListTag(10,List.of(forced,
                        newPortal(CENTER))));
            }
            Files.delete(path);
            try(var world=SavedWorldStart.open(root)){
                openTicketStorage(root,world);
                var input=world.prepareStockChunkTickets("fixture:deep");
                var writer=TicketSavedData.portalSave(input,TicketSavedData.stockTickets(input.data())).orElseThrow();
                byte[] appeared=writeTickets(path,List.of(forced));
                try{writer.checkpoint(Map.of());throw new AssertionError("absent ticket owner overwrote a newly appeared file");}
                catch(IOException expected){assert Arrays.equals(appeared,Files.readAllBytes(path));}
            }
        }finally{
            try(var paths=Files.walk(scratch)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }

    private static CompoundTag newPortal(ChunkPos pos){
        return new CompoundTag(Map.of("type",new StringTag("minecraft:portal"),"level",new IntTag(30),
                "ticks_left",new LongTag(300),"chunk_pos",new IntArrayTag(new int[]{pos.x(),pos.z()})));
    }

    private static void openTicketStorage(Path root,SavedWorldStart world)throws IOException {
        try(var zipped=new GZIPInputStream(Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
            var envelope=(CompoundTag)NbtCodec.readNamed(zipped.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
            world.openStockChunkStorage("fixture:deep",(CompoundTag)envelope.children().get("data"),
                    new SavedChunkTicks(NAMES,NAMES),FreshStockLighting::project);
        }
    }

    private static byte[] writeTickets(Path file,List<Tag> rows)throws IOException{
        var payload=new CompoundTag(Map.of("tickets",new ListTag(10,rows),"extra",new StringTag("kept")));
        var envelope=new CompoundTag(Map.of("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                "root_extra",new StringTag("kept"),"data",payload));
        byte[] bytes=NbtCodec.writeNamed(new Named("",envelope));
        Files.write(file,bytes);
        return bytes;
    }

    private static CompoundTag ticket(String type,int level,ChunkPos pos,Tag timer){
        var fields=new java.util.LinkedHashMap<String,Tag>();
        fields.put("type",new StringTag(type));
        fields.put("level",new IntTag(level));
        fields.put("chunk_pos",new IntArrayTag(new int[]{pos.x(),pos.z()}));
        fields.put("record_extra",new StringTag("kept"));
        if(timer!=null)fields.put("ticks_left",timer);
        return new CompoundTag(fields);
    }

    static void install(TicketedStockLevel level,ChunkPos pos)throws IOException {
        assert level.startWork(pos,true);
        assert !level.available(pos);
        assert !level.startWork(pos,false);
        assert level.available(pos);
    }

    static TicketedStockLevel level() {return level(EMPTY);}

    static TicketedStockLevel levelWithoutDocument() {
        var light=ChunkPacket.Light.fromLayers(List.of(),List.of());
        return level(new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos) {
                return Optional.of(new FreshStockLighting.Full(
                        new ChunkPacket(pos,List.of(),new byte[0],List.of(),light),EMPTY));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,
                    AtomicBoolean permit) {
                throw new AssertionError("readiness proof must not publish");
            }
        });
    }

    private static TicketedStockLevel level(SavedChunkTicks.Queues center) {
        var source=new TicketedStockChunks.Storage() {
            public Optional<FreshStockLighting.Full> load(ChunkPos pos) throws IOException {
                var doc=ChunkNbtDocument.createFull(pos,-4);
                var tags=new java.util.LinkedHashMap<>(doc.tag().children());
                tags.put("isLightOn",new ByteTag((byte)1));
                doc=doc.withTag(new CompoundTag(tags));
                var decoded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(-64,24,true));
                return Optional.of(new FreshStockLighting.Full(decoded.packet(),pos.equals(CENTER)?center:EMPTY,doc));
            }
            public Optional<FreshStockLighting.Full> publishIfAbsent(ChunkPos pos,FreshStockLighting.Generated data,AtomicBoolean permit) {
                throw new AssertionError("readiness proof must not publish");
            }
        };
        return level(source);
    }

    static TicketedStockLevel level(TicketedStockChunks.Storage source) {
        return new TicketedStockLevel(4,1,source,at->{throw new AssertionError("readiness proof must not generate");},
                new Immediate(),true,new SavedChunkTicks(NAMES,NAMES),()->0L);
    }

    private static final class Immediate extends AbstractExecutorService {
        public void execute(Runnable job){job.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long time,TimeUnit unit){return false;}
    }
}
