package calcite.world;

import calcite.data.ProgressJson;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class CompletePlayerCheckpointTest {
    private static final UUID ID=new UUID(506,202);
    private static final LoginConfigurationSession.Result VERIFIED=new LoginConfigurationSession.Result(
            new LoginPackets.Profile(ID,"ResidentCheckpoint",List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final String NBT="players/data/"+ID+".dat",STATS="players/stats/"+ID+".json",
            ADV="players/advancements/"+ID+".json";
    private static final FileTime STAMP=FileTime.fromMillis(1_650_000_000_000L);

    public static void main(String[] args)throws Exception{
        var scratch=Files.createTempDirectory("complete-player-checkpoint");
        try{
            if(args.length==2&&args[0].equals("--local-save-witness")){
                localLeaseDrains(Files.createDirectory(scratch.resolve("local-lease-drain")),Path.of(args[1]));return;
            }
            if(args.length==1&&args[0].equals("--mixed")){
                mixedPlayer(Files.createDirectory(scratch.resolve("mixed-live")),false);
                mixedPlayer(Files.createDirectory(scratch.resolve("mixed-fault")),true);return;
            }
            if(args.length!=0)throw new IllegalArgumentException("optional --local-save-witness <folder>");
            var success=Files.createDirectory(scratch.resolve("success"));
            completed(success);
            mixedPlayer(Files.createDirectory(scratch.resolve("mixed-live")),false);
            mixedPlayer(Files.createDirectory(scratch.resolve("mixed-fault")),true);
            refusal(Files.createDirectory(scratch.resolve("refusal")));
            failedDeparture(Files.createDirectory(scratch.resolve("failed-departure")));
            indexedSparseFamily(Files.createDirectory(scratch.resolve("indexed-sparse")));
            outOfOrderFamily(Files.createDirectory(scratch.resolve("out-of-order")));
            malformedPendingRead(Files.createDirectory(scratch.resolve("invalid-pending")));
            localLeaseDrains(Files.createDirectory(scratch.resolve("local-lease-drain")),null);
            var registryPath=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            if(registryPath!=null)configurationAckBarrier(Files.createDirectory(scratch.resolve("config-ack")),Path.of(registryPath));
            var direct=departing(Files.createDirectory(scratch.resolve("direct")),false);
            var queued=departing(Files.createDirectory(scratch.resolve("queued")),true);
            assert direct.keySet().equals(queued.keySet());
            for(var key:direct.keySet())assert Arrays.equals(direct.get(key),queued.get(key)):key;
            System.out.println("CompletePlayerCheckpointTest: real reserved player recipe, statistics and advancements, grouped journal, cold restore, preflight refusal and held departing save family");
        }finally{
            try(var files=Files.walk(scratch)){
                for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }

    /** Actual current reserved player snapshot/ordered storage lane with the
     * same ordinary named mixed owner used by the stock autosave dispatch. */
    private static void mixedPlayer(Path folder,boolean fault)throws Exception{
        var f=setup(folder);var olderLevel=Files.readAllBytes(f.world.resolve("level.dat"));
        var captured=new LinkedHashMap<String,byte[]>();var attempts=new int[1];
        byte[] desired=adv("2026-12-23 11:00:01 +0000");
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor()){
            assert owner.coalesceJournaledOrdinaryRegionSync();
            var clock=owner.prepareStockClockSave();var start=clock.start();
            var schedule=owner.prepareStockFunctionSchedule();var sequences=owner.prepareStockRandomSequences();var watches=owner.prepareStockStopwatches();
            assert sequences.enableOrdinaryPeriodicRetry();owner.enableOrdinaryAncillaryRetry(schedule,watches);assert clock.enableOrdinaryLevelRetry();
            watches.handedMillis(1000);schedule.checkpoint();sequences.checkpoint();watches.checkpoint();
            var rules=owner.stockGameRules();clock.bindRules(rules);rules.set("random_tick_speed",2);
            var baselineClocks=start.clocks().tick(true,true);
            clock.checkpoint(start.metadata().time(),baselineClocks,2999,calcite.wire.PlayJoinPackets.Difficulty.NORMAL);
            clock.checkpoint(start.metadata().time(),baselineClocks,3000,calcite.wire.PlayJoinPackets.Difficulty.NORMAL);
            olderLevel=Files.readAllBytes(f.world.resolve("level.dat"));
            var oldLevel=olderLevel;
            owner.observeMixedPlayerPrimary(()->{
                if(++attempts[0]!=1)return;
                var frame=RescueJournalFrames.read(Files.readAllBytes(f.journals.resolve("journal-1.bin"))).batches().stream().filter(batch->batch.tick()==71).toList();
                assert frame.size()==1:"one mixed actual player frame";
                var records=frame.getFirst().records();
                assert records.stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT,STATS,ADV,"level.dat","data/minecraft/world_clocks.dat","data/minecraft/game_rules.dat")):
                        records.stream().map(RescueJournalFrames.Record::key).toList();
                for(var row:records)captured.put(row.key(),row.payload());
                assert Arrays.equals(captured.get(NBT),Files.readAllBytes(f.world.resolve(NBT)));
                assert Arrays.equals(f.oldNbt,Files.readAllBytes(f.world.resolve(NBT+"_old")));
                assert Arrays.equals(f.oldStats,Files.readAllBytes(f.world.resolve(STATS)))&&Arrays.equals(f.oldAdv,Files.readAllBytes(f.world.resolve(ADV)));
                assert Arrays.equals(oldLevel,Files.readAllBytes(f.world.resolve("level.dat")));
                assert !owner.checkpointDrainedRescue();
                if(fault)throw new IOException("known primary pair moved before progress witness");
            });
            try(var lease=owner.reservePlayer(VERIFIED)){
                var prepared=storage.submit(lease::prepare).get();var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
                var vitals=new StockPlayVitals(joined.savedData());
                var book=recipeBook(prepared,joined);
                rules.set("random_tick_speed",4);
                owner.rescueTick(71);
                var first=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                        vitals,book,null,stats(19).saveJson(),desired);
                var clocks=baselineClocks.tick(true,true);
                boolean success;
                try{
                    success=owner.checkpointOrdinaryPlayersAndLevel(List.of(first),storage,clock,
                            start.metadata().time()+1,clocks,3001,calcite.wire.PlayJoinPackets.Difficulty.HARD,null,null,schedule,sequences,watches);
                }catch(SavedWorldStart.SaveWriteUncertain fenced){
                    if(!fault)throw fenced;assert fenced.part()==SavedWorldStart.SaveWriteUncertain.Part.PLAYER;throw fenced;
                }
                assert !fault&&success:"current player mixed capture must actually be selected";
                assert attempts[0]==1&&captured.size()==6;
                for(var row:captured.entrySet())assert Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))):row.getKey();
                // Younger live pose changes, progress stays exactly the same.
                owner.rescueTick(72);
                var second=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.75),new PlayerInventory<>(),0,
                        vitals,book,null,stats(19).saveJson(),desired);
                assert owner.checkpointOrdinaryPlayersAndLevel(List.of(second),storage,clock,start.metadata().time()+2,
                        clocks.tick(true,true),3002,calcite.wire.PlayJoinPackets.Difficulty.HARD,null,null,schedule,sequences,watches);
                var later=read(f).batches().stream().filter(batch->batch.tick()==72).toList();
                assert later.size()==1;
                assert later.getFirst().records().stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT,"level.dat","data/minecraft/world_clocks.dat"));
                assert Arrays.equals(captured.get(NBT),Files.readAllBytes(f.world.resolve(NBT+"_old")));
                for(var row:later.getFirst().records())captured.put(row.key(),row.payload());
                lease.closeAfterPlayShutdown();
            }
        }catch(IOException failure){if(!fault||attempts[0]!=1||captured.isEmpty())throw failure;}
        try(var recovered=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",16<<20)){
            for(var row:captured.entrySet())assert Arrays.equals(row.getValue(),Files.readAllBytes(f.world.resolve(row.getKey()))):"cold "+row.getKey();
        }
        System.out.println("actual reserved player mixed: "+(fault?"primary pair moved, progress refused, exact whole family cold":"older full player/level family, younger pose only, exact cold"));
    }

    /** Real encrypted verified connection: finish CONFIG while the serial
     * predecessor is held, dispose one unacknowledged attempt, then acknowledge
     * a second attempt and keep PLAY/entity allocation behind the writer. */
    private static void configurationAckBarrier(Path folder,Path registryFile)throws Exception{
        var f=setup(folder);
        var registry=PinnedVanillaRegistrySnapshot.load(registryFile);
        UUID serverId=new UUID(33,44);
        var profile=new LoginPackets.Profile(ID,"Resident",List.of());
        var loopback=java.net.InetAddress.getByName("127.0.0.1");
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();
            var peers=Executors.newVirtualThreadPerTaskExecutor();
            var listener=new java.net.ServerSocket();
            var lease=owner.reservePlayer(VERIFIED)){
            listener.bind(new java.net.InetSocketAddress(loopback,0));
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
            var gate=new CountDownLatch(1);
            storage.submit(()->{gate.await();return null;});
            java.util.concurrent.atomic.AtomicReference<PreparedWorldPlay> active=new java.util.concurrent.atomic.AtomicReference<>();
            java.util.concurrent.atomic.AtomicInteger allocated=new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger reads=new java.util.concurrent.atomic.AtomicInteger();
            java.util.concurrent.atomic.AtomicInteger disposed=new java.util.concurrent.atomic.AtomicInteger();
            var ack=new CountDownLatch(1);
            try{
                owner.rescueTick(72);
                lease.drained(VERIFIED,close(joined,anchor,8.875));
                lease.stageStatistics(VERIFIED,stats(13).saveJson());
                lease.stageAdvancements(VERIFIED,adv("2026-12-23 11:00:02 +0000"));
                var terminal=lease.queueOrdinaryDeparture(storage).orElseThrow();
                java.util.concurrent.Callable<Void> serve=()->{
                    try(var accepted=listener.accept()){
                        accepted.setSoTimeout(8000);
                        var route=MinecraftProtocol.Handshake.decode(TcpFrameCodec.uncompressed().read(accepted.getInputStream()));
                        assert route.intent()==MinecraftProtocol.Intent.LOGIN&&route.protocolVersion()==779&&route.port()==listener.getLocalPort();
                        var session=new LoginConfigurationSession((name,digest,ip)->
                                profile.name().equals(name)&&ip.isLoopbackAddress()?Optional.of(profile):Optional.empty(),
                                owner.configuration(registry,"calcite-fixture"),serverId,32,true);
                        var preparation=PreparedWorldPlay.verifiedPreparationWithBarrier(
                                receipt->{throw new IOException("unexpected ordinary preparation");},receipt->{
                                    var receiptOwner=owner.capturePendingReconnect(receipt).orElseThrow(()->new IOException("pending family unavailable"));
                                    reads.incrementAndGet();
                                    return Optional.of(new PreparedWorldPlay.DeferredVerifiedOwner(verified->{
                                        ack.countDown();
                                        try{return storage.submit(()->PreparedWorldPlay.preparePendingReconnect(owner,verified,receiptOwner,
                                                ()->17,allocated::incrementAndGet,(connection,saved,join,pos)->
                                                        PreparedWorldLifecycleTest.presentation(owner,connection,saved,join,pos,registry,false))).get();}
                                        catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
                                        catch(ExecutionException e){throw new IOException(e.getCause());}
                                    },()->{receiptOwner.close();disposed.incrementAndGet();}));
                                },active::set);
                        session.runWithPreparedLoopback(accepted,preparation);
                        return null;
                    }
                };
                // First peer closes without an ACK. The writer remains held
                // and no successor can claim an entity or reserve an owner.
                var first=peers.submit(serve);
                try(var socket=new java.net.Socket(loopback,listener.getLocalPort())){
                    socket.setSoTimeout(8000);var client=new SavedWorldTcpAdmissionTest.Client(socket);
                    client.configure(profile,listener.getLocalPort(),profile.id(),serverId,false);
                    assert Arrays.equals(client.read(),ConfigurationPackets.finish());
                    assert reads.get()==1&&!terminal.isDone()&&allocated.get()==0&&active.get()==null;
                }
                try{first.get(8,TimeUnit.SECONDS);}catch(ExecutionException expected){}
                assert disposed.get()==1&&ack.getCount()==1&&!terminal.isDone();
                denied(()->owner.reservePlayer(VERIFIED));
                // A later independently verified peer receives Finish before
                // the same physical writer is released and then ACKs.
                var second=peers.submit(serve);
                try(var socket=new java.net.Socket(loopback,listener.getLocalPort())){
                    socket.setSoTimeout(8000);var client=new SavedWorldTcpAdmissionTest.Client(socket);
                    client.configure(profile,listener.getLocalPort(),profile.id(),serverId,false);
                    assert Arrays.equals(client.read(),ConfigurationPackets.finish());
                    client.send(ConfigurationPackets.acceptedFinish());
                    assert ack.await(5,TimeUnit.SECONDS);
                    assert reads.get()==2&&active.get()==null&&allocated.get()==0&&!terminal.isDone();
                    assert Arrays.equals(f.oldNbt,Files.readAllBytes(f.world.resolve(NBT)));
                    assert read(f).batches().isEmpty();
                    denied(()->owner.reservePlayer(VERIFIED));
                    gate.countDown();assert terminal.get(5,TimeUnit.SECONDS);
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(6);
                    while(allocated.get()==0&&System.nanoTime()<deadline){
                        var play=active.get();if(play!=null)play.tick(0);
                        Thread.sleep(1);
                    }
                    assert allocated.get()==1;
                    var body=client.read();
                    assert PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(body).varInt()).equals("login");
                    var current=new PlayerSaveFiles(f.world.resolve("players/data"),Clock.systemUTC()).load(ID).orElseThrow().data();
                    assert SavedPlayerPosition.read(current).position().orElseThrow().x()==8.875;
                }finally{
                    var play=active.get();if(play!=null)play.close();
                    try{second.get(8,TimeUnit.SECONDS);}catch(ExecutionException expected){}
                }
                assert disposed.get()==2&&allocated.get()==1&&read(f).batches().size()==1;
                System.out.println("verified encrypted CONFIG ACK barrier: cancel then rejoin; one physical predecessor journal, one entity after durability");
            }finally{gate.countDown();}
        }
    }

    private record Fixture(Path world,Path journals,byte[] oldNbt,byte[] oldStats,byte[] oldAdv){}
    private static Fixture setup(Path folder)throws Exception{
        var world=Files.createDirectory(folder.resolve("world"));
        var journals=Files.createDirectory(folder.resolve("rescue"));
        SavedWorldStartTest.setUp(world);
        var source=(CompoundTag)NbtCodec.readNetwork(recipeFixture("learned-saved"));
        var prior=new CompoundTag(Map.of("recipeBook",source.children().get("recipeBook"),"FixtureExtra",new StringTag("keep"),"SelectedItemSlot",new IntTag(0)));
        new PlayerSaveFiles(world.resolve("players/data"),Clock.systemUTC()).save(ID,PlayerSaveFiles.withPose(prior,"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
        new PlayerStatisticsFiles(world).save(ID,stats(3));
        new PlayerProgressFiles(world).saveAdvancementsSnapshot(ID,adv("2026-12-23 11:00:00 +0000"),bytes->{});
        return new Fixture(world,journals,Files.readAllBytes(world.resolve(NBT)),Files.readAllBytes(world.resolve(STATS)),Files.readAllBytes(world.resolve(ADV)));
    }

    @FunctionalInterface private interface Checked{void run()throws Exception;}
    private static void denied(Checked action)throws Exception{
        try{action.run();throw new AssertionError("operation was accepted");}catch(IOException expected){}
    }

    /** A held earlier resident write and its final departure: raw file bytes, previous
     * root, ordered journal key/payload and tick must match direct serialized saves. */
    private static Map<String,byte[]> departing(Path folder,boolean queue)throws Exception{
        var f=setup(folder);
        var results=new LinkedHashMap<String,byte[]>();
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);
            var anchor=prepared.realmAnchor(VERIFIED,joined);
            var vitals=new StockPlayVitals(joined.savedData());
            var book=recipeBook(prepared,joined);
            owner.rescueTick(50);
            var first=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    vitals,book,null,stats(8).saveJson(),adv("2026-12-23 11:00:01 +0000"));
            var release=new java.util.concurrent.CountDownLatch(1);
            var between=new java.util.concurrent.CountDownLatch(1);
            SavedWorldStart.PendingDepartureRead pendingRead=null;
            SavedWorldStart.PendingDepartureDocuments kept=null;
            SavedWorldStart.PendingReconnect reconnect=null;
            var candidate=new LoginConfigurationSession.Result(VERIFIED.profile(),VERIFIED.clientInformation(),Optional.empty(),true);
            storage.execute(()->{try{release.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
            try{
                java.util.concurrent.Future<Void> earlier;
                if(queue){
                    try(var dead=Executors.newSingleThreadExecutor()){
                        dead.shutdown();
                        try{lease.queueCheckpoint(first,dead);throw new AssertionError("checkpoint on closed lane");}
                        catch(java.util.concurrent.RejectedExecutionException expected){}
                    }
                    assertEmptyVersions(lease);
                    earlier=lease.queueCheckpoint(first,storage);
                    assert !(earlier instanceof Runnable)&&!earlier.cancel(true);
                    var initial=version(lease,SavedWorldStart.PendingPlayerFile.DATA);
                    assert initial.tick()==50&&!initial.departing()&&!initial.writing();
                    for(var key:SavedWorldStart.PendingPlayerFile.values())assert version(lease,key).equals(initial);
                    assert lease.openPendingDepartureRead(VERIFIED).isEmpty();
                    denied(()->lease.queueCheckpoint(first,storage));
                    storage.execute(()->{try{between.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
                }else earlier=storage.submit(()->{lease.writeCheckpoint(first);return null;});
                owner.rescueTick(72);
                lease.drainedLiveStockWithBook(VERIFIED,close(joined,anchor,8.875),new PlayerInventory<>(),null,1,vitals,book,null);
                var progress=adv("2026-12-23 11:00:02 +0000");
                lease.stageStatistics(VERIFIED,stats(13).saveJson());
                lease.stageAdvancements(VERIFIED,progress);
                Arrays.fill(progress,(byte)0); // caller bytes are never the writer's bytes
                java.util.concurrent.Future<Boolean> terminal;
                if(queue){
                    var initial=version(lease,SavedWorldStart.PendingPlayerFile.DATA);
                    try(var other=Executors.newSingleThreadExecutor()){
                        denied(()->lease.queueOrdinaryDeparture(other)); // Cannot bypass predecessor.
                    }
                    assert lease.hasDetachedWrite();
                    for(var key:SavedWorldStart.PendingPlayerFile.values())assert version(lease,key).equals(initial);
                    terminal=lease.queueOrdinaryDeparture(storage).orElseThrow();
                    var successor=version(lease,SavedWorldStart.PendingPlayerFile.DATA);
                    assert successor.sequence()>initial.sequence()&&successor.tick()==72&&successor.departing()&&!successor.writing();
                    for(var key:SavedWorldStart.PendingPlayerFile.values())assert version(lease,key).equals(successor);
                    pendingRead=lease.openPendingDepartureRead(VERIFIED).orElseThrow();
                    kept=pendingRead.read();
                    assert owner.capturePendingReconnect(VERIFIED).isEmpty();
                    reconnect=owner.capturePendingReconnect(candidate).orElseThrow();
                    var heldReconnect=reconnect;
                    assert heldReconnect.generation()==successor.sequence();
                    assert owner.capturePendingReconnect(candidate).isEmpty();
                    denied(()->heldReconnect.reserveAfterWrite(candidate)); // no durable acknowledgement yet
                    denied(()->heldReconnect.reserveAfterWrite(VERIFIED));  // exact next session only
                    assert kept.sequence()==successor.sequence()&&kept.tick()==72;
                    assert SavedPlayerPosition.read(kept.data()).position().orElseThrow().x()==8.875;
                    assert kept.data().children().get("SelectedItemSlot").equals(new IntTag(1));
                    var encoded=PlayerSaveFiles.prepare(ID,kept.data());
                    denied(()->PlayerSaveFiles.readPrepared(new UUID(506,203),encoded));
                    var wrongFields=new LinkedHashMap<>(kept.data().children());
                    wrongFields.put("UUID",new IntArrayTag(new int[]{0,506,0,203}));
                    denied(()->PlayerSaveFiles.readPrepared(ID,PlayerSaveFiles.prepare(ID,new CompoundTag(wrongFields))));
                    var statsData=kept.statistics().orElseThrow();
                    assert statsData.data().equals(calcite.data.JsonReader.parseDocument(stats(13).saveJson()));
                    var impostor=new LoginConfigurationSession.Result(VERIFIED.profile(),VERIFIED.clientInformation(),Optional.empty(),true);
                    denied(()->lease.openPendingDepartureRead(impostor));
                    assert kept.advancements().isPresent();
                    assert !(terminal instanceof Runnable);
                    assert !terminal.isDone()&&!terminal.cancel(true);
                    denied(()->lease.queueOrdinaryDeparture(storage));
                    denied(()->lease.stageStatistics(VERIFIED,stats(99).saveJson()));
                    denied(()->lease.stageAdvancements(VERIFIED,new byte[]{1,2,3}));
                    denied(lease::discardDrained);
                    denied(()->owner.reservePlayer(VERIFIED));
                    assert read(f).batches().isEmpty();
                    assert Arrays.equals(f.oldNbt,Files.readAllBytes(f.world.resolve(NBT)));
                    assert Arrays.equals(f.oldStats,Files.readAllBytes(f.world.resolve(STATS)));
                    assert Arrays.equals(f.oldAdv,Files.readAllBytes(f.world.resolve(ADV)));
                }else terminal=storage.submit(()->{lease.flush();return true;});
                owner.rescueTick(100);
                release.countDown();earlier.get();
                if(queue){
                    for(var key:SavedWorldStart.PendingPlayerFile.values()){
                        var successor=version(lease,key);
                        assert successor.tick()==72&&successor.departing()&&!successor.writing();
                    }
                    // Predecessor acknowledgement retired only its own sequence.
                    assert read(f).batches().size()==1;
                    assert pendingRead.read().equals(kept);
                    denied(()->owner.reservePlayer(VERIFIED));
                    // The serial writer has begun its terminal publication but
                    // cannot obtain the world I/O monitor. The kept snapshot
                    // still reads without consulting that writer's disk.
                    synchronized(owner){
                        between.countDown();
                        long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
                        while(!version(lease,SavedWorldStart.PendingPlayerFile.DATA).writing()&&System.nanoTime()<deadline)
                            Thread.sleep(1);
                        assert version(lease,SavedWorldStart.PendingPlayerFile.DATA).writing();
                        assert pendingRead.read().equals(kept);
                        // Cancel the first candidate, then let a different peer
                        // thread read the new attempt with disk monitor still held.
                        reconnect.close();
                        try(var peers=Executors.newSingleThreadExecutor()){
                            reconnect=peers.submit(()->owner.capturePendingReconnect(candidate).orElseThrow())
                                    .get(5,java.util.concurrent.TimeUnit.SECONDS);
                        }
                        assert reconnect.generation()==version(lease,SavedWorldStart.PendingPlayerFile.DATA).sequence();
                        assert !terminal.isDone();
                    }
                }
                assert terminal.get();
                assertEmptyVersions(lease);
                if(queue){
                    denied(pendingRead::read);
                    denied(()->lease.openPendingDepartureRead(VERIFIED));
                    var data=new PlayerSaveFiles(f.world.resolve("players/data"),Clock.systemUTC()).load(ID).orElseThrow().data();
                    assert Arrays.equals(NbtCodec.writeNetwork(kept.data()),NbtCodec.writeNetwork(data));
                    var progressFiles=new PlayerProgressFiles(f.world);
                    assert kept.statistics().equals(progressFiles.load(PlayerProgressFiles.Kind.STATISTICS,ID));
                    assert kept.advancements().equals(progressFiles.load(PlayerProgressFiles.Kind.ADVANCEMENTS,ID));
                }
            }finally{release.countDown();between.countDown();}
            var batches=read(f).batches();
            assert batches.size()==2;
            assert batches.get(0).tick()==50&&batches.get(1).tick()==72;
            for(var b:batches){
                assert b.records().stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT,STATS,ADV));
                for(var r:b.records()){
                    assert r.tick()==b.tick();
                    results.put(r.tick()+"/"+r.key(),r.payload());
                }
            }
            for(var key:List.of(NBT,STATS,ADV,NBT+"_old"))results.put(key,Files.readAllBytes(f.world.resolve(key)));
            assert Arrays.equals(results.get(NBT+"_old"),results.get("50/"+NBT));
            for(var key:List.of(NBT,STATS,ADV))assert Arrays.equals(results.get(key),results.get("72/"+key));
            // The held snapshot did not release the UUID early; a fresh session after
            // the actual commit still uses the normal verified admission and disk data.
            if(queue){
                var held=Objects.requireNonNull(reconnect);
                try(held;var next=storage.submit(()->held.reserveAfterWrite(candidate)).get()){
                    denied(()->held.reserveAfterWrite(candidate));
                    var after=storage.submit(next::prepare).get();
                    var placement=after.begin(candidate,()->17);
                    assert placement.tick()==PlayerPlacement.State.READY;
                    assert placement.commit(()->481).position().x()==8.875;
                    next.closeAfterPlayShutdown();
                }
            }else try(var next=owner.reservePlayer(VERIFIED)){
                var after=storage.submit(next::prepare).get();
                var newJoin=joined(after);
                assert newJoin.position().x()==8.875;
                next.closeAfterPlayShutdown();
            }
        }
        Files.write(f.world.resolve(NBT),f.oldNbt);
        Files.write(f.world.resolve(STATS),f.oldStats);Files.write(f.world.resolve(ADV),f.oldAdv);
        try(var recovered=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",16<<20)){
            for(var key:List.of(NBT,STATS,ADV))assert Arrays.equals(results.get(key),Files.readAllBytes(f.world.resolve(key)));
        }
        return results;
    }

    /** An earlier checkpoint failing after handoff must also fence the final save,
     * without publishing partial family data or losing another player's reservation. */
    private static void failedDeparture(Path folder)throws Exception{
        var fixture=setup(folder);
        try(var owner=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
            var snapshot=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    new StockPlayVitals(joined.savedData()),null,null,stats(8).saveJson(),null);
            var gate=new java.util.concurrent.CountDownLatch(1);
            var between=new java.util.concurrent.CountDownLatch(1);
            storage.execute(()->{try{gate.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
            try{
                var earlier=lease.queueCheckpoint(snapshot,storage);
                storage.execute(()->{try{between.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
                lease.drained(VERIFIED,close(joined,anchor,8.875));
                lease.stageStatistics(VERIFIED,stats(11).saveJson());
                lease.stageAdvancements(VERIFIED,adv("2026-12-23 11:00:02 +0000"));
                var terminal=lease.queueOrdinaryDeparture(storage).orElseThrow();
                var candidate=new LoginConfigurationSession.Result(VERIFIED.profile(),VERIFIED.clientInformation(),Optional.empty(),true);
                var failedReconnect=owner.capturePendingReconnect(candidate).orElseThrow();
                var pending=lease.openPendingDepartureRead(VERIFIED).orElseThrow();
                assert pending.read().statistics().isPresent();
                Path statsPath=fixture.world.resolve(STATS);
                Files.delete(statsPath);Files.createDirectory(statsPath);
                gate.countDown();
                try{earlier.get();throw new AssertionError("published after an invalid progress target");}
                catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
                denied(pending::read); // successor still queued, predecessor failed
                denied(()->lease.openPendingDepartureRead(VERIFIED));
                between.countDown();
                try{terminal.get();throw new AssertionError("published after an invalid predecessor");}
                catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
                assertEmptyVersions(lease);
                try(failedReconnect){denied(()->failedReconnect.reserveAfterWrite(candidate));}
                denied(()->owner.reservePlayer(VERIFIED));
                var peer=new LoginConfigurationSession.Result(
                        new LoginPackets.Profile(new UUID(506,203),"Unrelated",List.of()),ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
                try(var unrelated=owner.reservePlayer(peer)){assert !unrelated.hasDetachedWrite();}
                assert Arrays.equals(fixture.oldNbt,Files.readAllBytes(fixture.world.resolve(NBT)));
                assert Arrays.equals(fixture.oldAdv,Files.readAllBytes(fixture.world.resolve(ADV)));
                assert read(fixture).batches().isEmpty();
            }finally{gate.countDown();between.countDown();}
        }
    }

    private static SavedWorldStart.PendingPlayerVersion version(SavedWorldStart.PlayerSession lease,SavedWorldStart.PendingPlayerFile file){
        return lease.pendingPlayerVersion(file).orElseThrow();
    }
    private static void assertEmptyVersions(SavedWorldStart.PlayerSession lease){
        for(var file:SavedWorldStart.PendingPlayerFile.values())assert lease.pendingPlayerVersion(file).isEmpty();
    }

    /** A sparse departing family must not hide an earlier progress document.
     * A rejected enqueue leaves its old index and UUID custody intact. */
    private static void indexedSparseFamily(Path folder)throws Exception{
        var fixture=setup(folder);
        try(var owner=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
            // Force the previous family to remain in flight before accepting another.
            owner.rescueTick(5);
            var first=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    new StockPlayVitals(joined.savedData()),null,null,stats(8).saveJson(),null);
            var gate=new java.util.concurrent.CountDownLatch(1);
            var between=new java.util.concurrent.CountDownLatch(1);
            storage.execute(()->{try{gate.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
            try{
                var earlier=lease.queueCheckpoint(first,storage);
                var prior=version(lease,SavedWorldStart.PendingPlayerFile.STATISTICS);
                assert lease.pendingPlayerVersion(SavedWorldStart.PendingPlayerFile.ADVANCEMENTS).isEmpty();
                storage.execute(()->{try{between.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
                owner.rescueTick(8);
                lease.drained(VERIFIED,close(joined,anchor,8.875));
                var terminal=lease.queueOrdinaryDeparture(storage).orElseThrow();
                var next=version(lease,SavedWorldStart.PendingPlayerFile.DATA);
                assert next.departing()&&next.tick()==8&&next.sequence()>prior.sequence();
                assert version(lease,SavedWorldStart.PendingPlayerFile.STATISTICS).equals(prior);
                denied(()->lease.openPendingDepartureRead(VERIFIED));
                gate.countDown();earlier.get();
                assert lease.pendingPlayerVersion(SavedWorldStart.PendingPlayerFile.STATISTICS).isEmpty();
                assert version(lease,SavedWorldStart.PendingPlayerFile.DATA).equals(next);
                var kept=lease.openPendingDepartureRead(VERIFIED).orElseThrow();
                var docs=kept.read();
                assert docs.statistics().isEmpty()&&docs.advancements().isEmpty();
                between.countDown();assert terminal.get();assertEmptyVersions(lease);
                denied(kept::read);
            }finally{gate.countDown();between.countDown();}
        }
        try(var owner=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
            var prior=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,9.0),new PlayerInventory<>(),0,
                    new StockPlayVitals(joined.savedData()),null,null,null,null);
            lease.queueCheckpoint(prior,storage).get();
            assertEmptyVersions(lease);
            denied(()->lease.queueCheckpoint(prior,storage));
            try{storage.submit(()->{lease.writeCheckpoint(prior);return null;}).get();throw new AssertionError("replayed handed capture");}
            catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
            lease.drained(VERIFIED,close(joined,anchor,9.125));
            try(var dead=Executors.newSingleThreadExecutor()){
                dead.shutdown();
                try{lease.queueOrdinaryDeparture(dead);throw new AssertionError("accepted on closed lane");}
                catch(java.util.concurrent.RejectedExecutionException expected){}
            }
            assertEmptyVersions(lease);assert lease.hasDetachedWrite();
            denied(()->owner.reservePlayer(VERIFIED));
            assert lease.queueOrdinaryDeparture(storage).orElseThrow().get();assertEmptyVersions(lease);
        }
    }

    /** A deliberately non-FIFO test lane must fail closed rather than apply
     * an old capture after its terminal snapshot. No production scheduler is changed. */
    private static void outOfOrderFamily(Path folder)throws Exception{
        var fixture=setup(folder);
        try(var owner=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
            var first=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    new StockPlayVitals(joined.savedData()),null,null,stats(8).saveJson(),null);
            var tasks=new ArrayList<Runnable>();
            var reordered=new java.util.concurrent.AbstractExecutorService(){
                public void execute(Runnable task){tasks.add(task);}
                public void shutdown(){}
                public List<Runnable> shutdownNow(){return List.of();}
                public boolean isShutdown(){return false;}
                public boolean isTerminated(){return false;}
                public boolean awaitTermination(long duration,java.util.concurrent.TimeUnit u){return false;}
            };
            var checkpoint=lease.queueCheckpoint(first,reordered);
            lease.drained(VERIFIED,close(joined,anchor,8.875));
            var departure=lease.queueOrdinaryDeparture(reordered).orElseThrow();
            assert tasks.size()==2;
            storage.submit(tasks.getLast()).get();
            try{departure.get();throw new AssertionError("out-of-order departure");}
            catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
            // Only the exact rejected successor is retired, not its predecessor.
            assert !version(lease,SavedWorldStart.PendingPlayerFile.DATA).departing();
            storage.submit(tasks.getFirst()).get();
            try{checkpoint.get();throw new AssertionError("stale predecessor");}
            catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
            assertEmptyVersions(lease);denied(()->owner.reservePlayer(VERIFIED));
            assert read(fixture).batches().isEmpty();
            assert Arrays.equals(fixture.oldNbt,Files.readAllBytes(fixture.world.resolve(NBT)));
            assert Arrays.equals(fixture.oldStats,Files.readAllBytes(fixture.world.resolve(STATS)));
            assert Arrays.equals(fixture.oldAdv,Files.readAllBytes(fixture.world.resolve(ADV)));
        }
    }

    /** Accepted local player saves keep their exclusive lease until the real
     * ordered checkpoint and departure have both acknowledged publication. */
    private static void localLeaseDrains(Path folder,Path witness)throws Exception{
        var fixture=setup(folder);
        var gate=new CountDownLatch(1);var between=new CountDownLatch(1);
        byte[] first,firstStats,firstAdv,finalData,finalStats,finalAdv;
        try(var owner=SavedWorldStart.openWithPlayerPoseContinuity(fixture.world);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);var anchor=prepared.realmAnchor(VERIFIED,joined);
            var snapshot=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    new StockPlayVitals(joined.savedData()),null,null,stats(8).saveJson(),adv("2026-12-23 11:00:01 +0000"));
            storage.submit(()->{gate.await();return null;});
            try{
                var checkpoint=lease.queueCheckpoint(snapshot,storage);
                storage.submit(()->{between.await();return null;});
                lease.drained(VERIFIED,close(joined,anchor,8.875));
                lease.stageStatistics(VERIFIED,stats(13).saveJson());
                var advancements=adv("2026-12-23 11:00:02 +0000");
                lease.stageAdvancements(VERIFIED,advancements);
                var departing=lease.queueOrdinaryDeparture(storage).orElseThrow();
                // A refused close neither ends the real session lock nor
                // cancels previously accepted work. New admission remains fenced.
                denied(owner::close);
                denied(()->SavedWorldStart.open(fixture.world));
                denied(()->owner.reservePlayer(VERIFIED));
                assert !checkpoint.isDone()&&!departing.isDone();
                assert Arrays.equals(fixture.oldNbt,Files.readAllBytes(fixture.world.resolve(NBT)));
                gate.countDown();checkpoint.get(5,TimeUnit.SECONDS);
                first=Files.readAllBytes(fixture.world.resolve(NBT));
                assert SavedPlayerPosition.read(new PlayerSaveFiles(fixture.world.resolve("players/data"),Clock.systemUTC())
                        .load(ID).orElseThrow().data()).position().orElseThrow().x()==8.625;
                firstStats=Files.readAllBytes(fixture.world.resolve(STATS));
                firstAdv=Files.readAllBytes(fixture.world.resolve(ADV));
                assert Arrays.equals(firstStats,stats(8).saveJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                denied(owner::close);denied(()->SavedWorldStart.open(fixture.world));
                between.countDown();assert departing.get(5,TimeUnit.SECONDS);
                assertEmptyVersions(lease);
                finalData=Files.readAllBytes(fixture.world.resolve(NBT));
                finalStats=Files.readAllBytes(fixture.world.resolve(STATS));
                finalAdv=Files.readAllBytes(fixture.world.resolve(ADV));
                assert Arrays.equals(first,Files.readAllBytes(fixture.world.resolve(NBT+"_old")));
                assert Arrays.equals(finalStats,stats(13).saveJson().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                assert Arrays.equals(finalAdv,advancements);
            }finally{gate.countDown();between.countDown();}
        }
        try(var cold=SavedWorldStart.openWithPlayerPoseContinuity(fixture.world)){
            var saved=new PlayerSaveFiles(fixture.world.resolve("players/data"),Clock.systemUTC()).load(ID).orElseThrow();
            assert SavedPlayerPosition.read(saved.data()).position().orElseThrow().x()==8.875;
            assert Arrays.equals(first,Files.readAllBytes(fixture.world.resolve(NBT+"_old")));
            assert Arrays.equals(finalData,Files.readAllBytes(fixture.world.resolve(NBT)));
            assert Arrays.equals(finalStats,Files.readAllBytes(fixture.world.resolve(STATS)));
            assert Arrays.equals(finalAdv,Files.readAllBytes(fixture.world.resolve(ADV)));
        }
        if(witness!=null){
            Files.createDirectories(witness);
            Files.write(witness.resolve("old.dat"),fixture.oldNbt);
            Files.write(witness.resolve("first.dat"),first);Files.write(witness.resolve("first-stats.json"),firstStats);
            Files.write(witness.resolve("first-adv.json"),firstAdv);
            Files.write(witness.resolve("last.dat"),finalData);Files.write(witness.resolve("last-stats.json"),finalStats);
            Files.write(witness.resolve("last-adv.json"),finalAdv);
        }
        System.out.println("ordered local player lease close: two held generations, both close refusals preserve lease and bytes, exact four cold files");
    }

    /** A bad kept document is never replaced by valid but older disk data. */
    private static void malformedPendingRead(Path folder)throws Exception{
        var f=setup(folder);
        try(var owner=SavedWorldStart.openWithRescueJournal(f.world,f.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();var joined=joined(prepared);
            var anchor=prepared.realmAnchor(VERIFIED,joined);
            var gate=new java.util.concurrent.CountDownLatch(1);
            storage.execute(()->{try{gate.await();}catch(InterruptedException ex){Thread.currentThread().interrupt();}});
            try{
                lease.drained(VERIFIED,close(joined,anchor,8.875));
                // Actual writer rejects current-version invalid progress; the
                // pending loader must likewise refuse, not consult the old file.
                lease.stageAdvancements(VERIFIED,new byte[]{(byte)0xff});
                var future=lease.queueOrdinaryDeparture(storage).orElseThrow();
                var receipt=lease.openPendingDepartureRead(VERIFIED).orElseThrow();
                denied(receipt::read);
                assert Arrays.equals(f.oldAdv,Files.readAllBytes(f.world.resolve(ADV)));
                gate.countDown();
                try{future.get();throw new AssertionError("invalid pending snapshot published");}
                catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
                denied(receipt::read);
                assert read(f).batches().isEmpty();
                assert Arrays.equals(f.oldNbt,Files.readAllBytes(f.world.resolve(NBT)));
                assert Arrays.equals(f.oldStats,Files.readAllBytes(f.world.resolve(STATS)));
            }finally{gate.countDown();}
        }
    }

    private static void completed(Path folder)throws Exception{
        var fixture=setup(folder);
        byte[] savedNbt,savedStats,savedAdv;
        try(var owner=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);
            var anchor=prepared.realmAnchor(VERIFIED,joined);
            var book=recipeBook(prepared,joined);
            var vitals=new StockPlayVitals(joined.savedData());
            byte[] changedAdv=adv("2026-12-23 11:00:01 +0000");
            String changedStats=stats(9).saveJson();
            owner.rescueTick(71);
            var first=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    vitals,book,null,changedStats,changedAdv);
            // The bound owner must not accidentally perform synchronous storage itself.
            try{lease.writeCheckpoint(first);throw new AssertionError("owner wrote checkpoint directly");}
            catch(IOException expected){assert expected.getMessage().contains("storage lane");}
            // The storage lane may publish later than the captured owner turn.
            owner.rescueTick(90);
            storage.submit(()->{lease.writeCheckpoint(first);return null;}).get();
            byte[] primary=Files.readAllBytes(fixture.world.resolve(NBT));
            var data=new PlayerSaveFiles(fixture.world.resolve("players/data"),Clock.systemUTC()).load(ID).orElseThrow().data();
            assert data.children().get("FixtureExtra").equals(new StringTag("keep"));
            assert Arrays.equals(recipeFixture("seen-saved"),NbtCodec.writeNetwork(
                    new CompoundTag(Map.of("recipeBook",data.children().get("recipeBook")))));
            assert new PlayerStatisticsFiles(fixture.world).load(ID,false).orElseThrow().value("minecraft:custom","minecraft:jump")==9;
            assert Arrays.equals(changedAdv,Files.readAllBytes(fixture.world.resolve(ADV)));
            var parsed=read(fixture);
            assert parsed.batches().size()==1;
            assert parsed.batches().getFirst().tick()==71:"resident journal used the disk lane tick";
            var records=parsed.batches().getFirst().records();
            assert records.stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT,STATS,ADV));
            assert records.stream().allMatch(r->r.tick()==71);
            assert Arrays.equals(records.get(0).payload(),primary);
            assert Arrays.equals(records.get(1).payload(),Files.readAllBytes(fixture.world.resolve(STATS)));
            assert Arrays.equals(records.get(2).payload(),Files.readAllBytes(fixture.world.resolve(ADV)));
            // Second owner checkpoint changes only position. Unchanged progress has no extra
            // journal frame records, filesystem replacement or time change.
            Files.setLastModifiedTime(fixture.world.resolve(STATS),STAMP);
            Files.setLastModifiedTime(fixture.world.resolve(ADV),STAMP);
            owner.rescueTick(91);
            var second=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.75),new PlayerInventory<>(),0,
                    vitals,book,null,changedStats,changedAdv);
            owner.rescueTick(120);
            storage.submit(()->{lease.writeCheckpoint(second);return null;}).get();
            var latest=read(fixture);
            assert latest.batches().size()==2;
            assert latest.batches().getLast().tick()==91:"resident journal used the disk lane tick";
            assert latest.batches().getLast().records().stream().allMatch(r->r.tick()==91);
            assert latest.batches().getLast().records().stream().map(RescueJournalFrames.Record::key).toList().equals(List.of(NBT));
            assert Files.getLastModifiedTime(fixture.world.resolve(STATS)).equals(STAMP);
            assert Files.getLastModifiedTime(fixture.world.resolve(ADV)).equals(STAMP);
            savedNbt=Files.readAllBytes(fixture.world.resolve(NBT));
            savedStats=Files.readAllBytes(fixture.world.resolve(STATS));
            savedAdv=Files.readAllBytes(fixture.world.resolve(ADV));
            assert Arrays.equals(primary,Files.readAllBytes(fixture.world.resolve(NBT+"_old")));
            // Do not rely on a later final-close save; checkpoint already holds all these bytes.
            lease.closeAfterPlayShutdown();
        }
        // Simulate an interrupted publication's older durable file images independently of
        // the fully synced recovery journal; the actual cold startup must restore all three.
        Files.write(fixture.world.resolve(NBT),fixture.oldNbt);
        Files.write(fixture.world.resolve(STATS),fixture.oldStats);
        Files.write(fixture.world.resolve(ADV),fixture.oldAdv);
        try(var reopened=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20)){
            assert reopened.metadata().name().equals("Earlier world");
            assert Arrays.equals(Files.readAllBytes(fixture.world.resolve(NBT)),savedNbt);
            assert Arrays.equals(Files.readAllBytes(fixture.world.resolve(STATS)),savedStats);
            assert Arrays.equals(Files.readAllBytes(fixture.world.resolve(ADV)),savedAdv);
        }
    }

    private static void refusal(Path folder)throws Exception{
        var fixture=setup(folder);
        try(var owner=SavedWorldStart.openWithRescueJournal(fixture.world,fixture.journals,"world",16<<20);
            var storage=Executors.newSingleThreadExecutor();var lease=owner.reservePlayer(VERIFIED)){
            var prepared=storage.submit(lease::prepare).get();
            var joined=joined(prepared);
            var anchor=prepared.realmAnchor(VERIFIED,joined);
            Path target=fixture.world.resolve(STATS);
            // Real out-of-band storage fault after the player was admitted.
            Files.delete(target);Files.createDirectory(target);
            var snapshot=lease.checkpointLiveStockSnapshot(VERIFIED,close(joined,anchor,8.625),new PlayerInventory<>(),0,
                    new StockPlayVitals(joined.savedData()),null,null,stats(4).saveJson(),adv("2026-12-23 11:00:01 +0000"));
            try{storage.submit(()->{lease.writeCheckpoint(snapshot);return null;}).get();throw new AssertionError("invalid progress target accepted");}
            catch(ExecutionException expected){assert expected.getCause() instanceof IOException;}
            assert Arrays.equals(Files.readAllBytes(fixture.world.resolve(NBT)),fixture.oldNbt);
            assert Arrays.equals(Files.readAllBytes(fixture.world.resolve(ADV)),fixture.oldAdv);
            assert Files.isDirectory(target)&&read(fixture).batches().isEmpty();
            Files.delete(target);Files.write(target,fixture.oldStats);
            try{storage.submit(()->{lease.writeCheckpoint(snapshot);return null;}).get();throw new AssertionError("failed session resumed");}
            catch(ExecutionException expected){assert expected.getCause() instanceof IOException&&expected.getCause().getMessage().contains("unavailable");}
            lease.closeAfterPlayShutdown();
        }
    }

    private static RescueJournalFrames.Read read(Fixture f)throws Exception{
        var parsed=RescueJournalFrames.read(Files.readAllBytes(f.journals.resolve("journal-1.bin")));
        assert parsed.problem()==null&&parsed.torn()==0;return parsed;
    }

    private static PlayerPlacement.Join joined(SavedWorldStart.Prepared prepared)throws Exception{
        var placement=prepared.begin(VERIFIED,()->17);
        assert placement.tick()==PlayerPlacement.State.READY;
        return placement.commit(()->481);
    }

    private static PreparedSavedRecipeBook recipeBook(SavedWorldStart.Prepared prepared,PlayerPlacement.Join joined)throws Exception{
        // Reuse the pinned native stick display fixture (1473, group 73), not an
        // invented whole stock catalog; the actual reservation binding is unchanged.
        var planks=new PlayRecipeBookPackets.NamedTag("minecraft:planks");
        var slot=new PlayRecipeBookPackets.IngredientSlot(planks);
        var shape=new PlayRecipeBookPackets.Shaped(1,2,List.of(slot,slot),
                new PlayRecipeBookPackets.Stack(StockItemData.id("minecraft:stick"),4),
                new PlayRecipeBookPackets.Item(StockItemData.id("minecraft:crafting_table")));
        var entry=new PlayRecipeBookPackets.Entry(1473,shape,OptionalInt.of(73),PlayRecipeBookPackets.Category.CRAFTING_MISC,
                Optional.of(List.of(planks,planks)),false,false);
        var catalog=new PlayerRecipeBook.Catalog(List.of(new PlayerRecipeBook.Recipe("minecraft:stick",false,true,List.of(entry))));
        var book=PlayerRecipeBook.fromSaved(catalog,joined.savedData()).orElseThrow();
        book.accept(new PlayRecipeBookPackets.ChangeSettings(PlayRecipeBookPackets.Tab.SMOKER,new PlayRecipePackets.BookTab(false,true)));
        book.accept(new PlayRecipeBookPackets.Seen(1473));
        var constructor=PreparedSavedRecipeBook.class.getDeclaredConstructor(SavedWorldStart.Prepared.class,
                LoginConfigurationSession.Result.class,PlayerPlacement.Join.class,PlayerRecipeBook.class);
        constructor.setAccessible(true);return constructor.newInstance(prepared,VERIFIED,joined,book);
    }

    private static byte[] recipeFixture(String key)throws IOException{
        try(var input=Objects.requireNonNull(CompletePlayerCheckpointTest.class.getResourceAsStream(
                "/calcite/wire/saved-learned-recipe-book-779.tsv"))){
            for(var row:new String(input.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var pair=row.split("\t",2);
                if(pair[0].equals(key))return HexFormat.of().parseHex(pair[1]);
            }
        }
        throw new IOException("missing recipe fixture "+key);
    }

    private static BoundedPlayTranscript.CloseInfo close(PlayerPlacement.Join joined,PlaySavedRealmTransfer.Anchor anchor,double x){
        var p=new Vec3(x,joined.position().y(),joined.position().z());
        var facing=new AuthoritativeMovement.Angles(joined.rotation().yaw(),joined.rotation().pitch());
        var physics=new AuthoritativeMovement.Physics(p,new Vec3(0,0,0),true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,facing,AuthoritativeMovement.Profile.SURVIVAL,
                p,p,new Vec3(0,0,0),10,0,0,false,0,true,false);
        return new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,motion,Optional.empty(),Optional.of(anchor));
    }

    private static PlayerStatistics stats(int value){var s=new PlayerStatistics(false);s.awardCustom("jump",value);return s;}
    private static byte[] adv(String time)throws IOException{
        return ProgressJson.advancements(Map.of("minecraft:story/root",Map.of("criteria",Map.of("done",time),"done",true)),
                MinecraftProtocol.DATA_VERSION,1<<20);
    }
}
