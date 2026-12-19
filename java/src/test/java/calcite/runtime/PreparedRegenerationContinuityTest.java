package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.MobEffects;
import calcite.game.PlayerEffects;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets.Profile;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import calcite.wire.PacketRegistry;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PlayEntityMetadata.Field;
import calcite.wire.PlayEntityMetadata.Decimal;
import calcite.wire.PlayEntityMetadata.EntityEffectParticles;
import calcite.wire.PlayEntityMetadata.Flag;
import calcite.wire.PlayJoinBootstrap;
import calcite.wire.PlayLevelInfoPackets;
import calcite.wire.PlayMobEffectPackets;
import calcite.wire.PlayRespawnPackets;
import calcite.wire.ProtocolException;
import calcite.world.LevelDatFile;
import calcite.world.LevelData;
import calcite.world.PreparedWorldLifecycleTest;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PreparedRegenerationContinuityTest {
    private static final UUID PLAYER = new UUID(501, 967);
    private static final Result ADMITTED = new Result(new Profile(PLAYER,"RegenProof",List.of()),
            ConfigurationPackets.ClientInformation.defaults(),Optional.empty(),true);
    private static final Field COLOR = new Field(10,new EntityEffectParticles(OptionalInt.of(0x26cd5cab)));
    private static final Field CLEAR = new Field(10,new EntityEffectParticles(OptionalInt.empty()));
    private static final Field AMBIENT = new Field(11,new Flag(true));
    private static final List<String> POST = List.of("minecraft:kept_shade");
    private static final int ENTITY = 300;
    private static final int UPDATE = id("update_mob_effect"), REMOVE = id("remove_mob_effect"),
            METADATA = id("set_entity_data"), HEALTH = id("set_health");

    public static void main(String[] args) throws Exception {
        var root = Files.createTempDirectory("calcite-prepared-regeneration");
        try {
            var refreshing = Files.createDirectory(root.resolve("refresh"));
            seed(refreshing,MobEffects.Kind.REGENERATION,601,19F,9,false);
            reject(refreshing,false,"peaceful");
            peaceful(refreshing);
            reject(refreshing,true,"fixture rejected join");
            var first = play(refreshing,false,true);
            equal(List.of(effect(601)),first.join());
            equal(List.of(effect(600),new PlayRespawnPackets.Health(19F+5F/6F,20,5F),
                    new PlayEntityMetadata.Update(ENTITY,List.of(tracked(19F+5F/6F),COLOR,AMBIENT)),
                    new PlayRespawnPackets.Health(20F,20,4F)),first.notices());
            equal(List.of(600),first.criteria());
            checkSave(refreshing,20F,599);
            var second=play(refreshing,true);
            equal(List.of(effect(599)),second.join());
            equal(List.of(new PlayEntityMetadata.Update(ENTITY,List.of(tracked(20F),COLOR,AMBIENT)),
                    new PlayRespawnPackets.Health(20F,20,4F)),second.notices());
            equal(List.of(),second.criteria());
            checkSave(refreshing,20F,598);

            var expiring = Files.createDirectory(root.resolve("expiry"));
            seed(expiring,MobEffects.Kind.REGENERATION,1,10F,0,true);
            var expired=play(expiring,true,false,true,true);
            equal(List.of(effect(1)),expired.join());
            equal(List.of(new PlayEntityMetadata.Update(ENTITY,List.of(tracked(10F),COLOR,AMBIENT)),
                    new PlayMobEffectPackets.Remove(ENTITY,9),new PlayRespawnPackets.Health(10F,20,5F),
                    new PlayEntityMetadata.Update(ENTITY,List.of(CLEAR))),expired.notices());
            equal(List.of(0),expired.criteria());
            checkSave(expiring,10F,-1);
            equal(List.of(),play(expiring,true).join());

            rejectClockComposition(expiring);

            var stockDrain = Files.createDirectory(root.resolve("stock-drain"));
            seed(stockDrain,MobEffects.Kind.REGENERATION,601,19F,9,true);
            rejectLegacyStockDrain(stockDrain);
            checkSave(stockDrain,19F+5F/6F,600);
            equal(List.of(effect(600)),play(stockDrain,true).join());

            var poisoned=Files.createDirectory(root.resolve("poison"));
            seed(poisoned,MobEffects.Kind.POISON,601,19F,9,true);
            reject(poisoned,false,"finite regeneration");
            System.out.println("Prepared local regeneration: pre-ACK effects, separate tracker passes, save/reopen and rejected admission.");
        } finally {
            try(var files=Files.walk(root)) {
                for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);
            }
        }
    }

    private record Visit(List<PlayMobEffectPackets.Update> join,List<Object> notices,List<Integer> criteria) {}

    private static void rejectLegacyStockDrain(Path root)throws Exception{
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);
            var storage=Executors.newSingleThreadExecutor();
            var lease=world.reservePlayer(ADMITTED)){
            var prepared=storage.submit(lease::prepare).get(10,TimeUnit.SECONDS);
            var placement=prepared.begin(ADMITTED,()->17);
            equal(PlayerPlacement.State.READY,placement.tick());
            var joined=placement.commit(()->ENTITY);
            var p=joined.position();
            var motion=new AuthoritativeMovement(prepared.collision(ADMITTED,joined),new Vec3(p.x(),p.y(),p.z()),
                    new AuthoritativeMovement.Angles(90,0));
            var staged=prepared.stagePreparedRegeneration(ADMITTED,joined,ignored->{});
            var snapshot=motion.snapshot();
            staged.status().attach(staged.anchor(),snapshot);
            prepared.activatePreparedRegeneration(ADMITTED,joined,staged);
            staged.status().tick(snapshot,ignored->{});
            var close=new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,snapshot,
                    Optional.empty(),Optional.of(staged.anchor()));
            try{
                lease.drainedStock(ADMITTED,close,new PlayerInventory<>(),null);
                throw new AssertionError("legacy stock drain silently replaced advanced regeneration");
            }catch(ProtocolException expected){
                if(!expected.getMessage().contains("saved stock drain"))throw expected;
            }
            equal(false,lease.hasDetachedWrite());
            lease.drained(ADMITTED,close);
            equal(true,lease.hasDetachedWrite());
            storage.submit(()->{lease.flush();return null;}).get(10,TimeUnit.SECONDS);
        }
    }

    private static Visit play(Path root,boolean... trackers)throws Exception {
        var allowed=new AtomicBoolean();
        var criteria=new ArrayList<Integer>();
        var peer=new Peer(false);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);
            var storage=Executors.newSingleThreadExecutor();
            var transport=Executors.newSingleThreadExecutor();
            var play=storage.submit(()->PreparedWorldPlay.prepareLocalRegeneration(world,ADMITTED,()->17,()->ENTITY,
                    (source,saved,joined,position)->PreparedWorldLifecycleTest.presentation(world,source,saved,joined,
                            position,null,false),allowed::get,change->{
                        equal(null,change.source());
                        criteria.add(change.effects().isEmpty()?0:change.effects().getFirst().now().duration());
                    })).get(10,TimeUnit.SECONDS)) {
            var running=transport.submit(()->{play.runLocal(peer);return null;});
            try {
                pumpToJoin(play,peer,running);
                peer.allow.countDown();
                if(!peer.reading.await(5,TimeUnit.SECONDS))throw new AssertionError("Play reader did not start");
                for(int i=0;i<trackers.length;i++){
                    allowed.set(trackers[i]);
                    play.tick(i*50L);
                    var pose=play.snapshot().orElseThrow();
                    equal(true,pose.awaitingTeleport());
                    equal(false,pose.loaded());
                }
            } finally { peer.allow.countDown();play.close(); }
            running.get(10,TimeUnit.SECONDS);
            storage.submit(()->{play.flush();return null;}).get(10,TimeUnit.SECONDS);
        }
        var join=new ArrayList<PlayMobEffectPackets.Update>();
        var post=new ArrayList<List<String>>();
        for(var body:peer.beforeChunks) {
            int id=new PacketReader(body).varInt();
            if(id==UPDATE)join.add(PlayMobEffectPackets.readUpdate(body));
            if(id==id("post_effects"))post.add(PlayLevelInfoPackets.readPostEffects(body));
        }
        equal(List.of(POST),post);
        var out=new ArrayList<Object>();
        for(var body:peer.out) {
            int id=new PacketReader(body).varInt();
            if(id==UPDATE)out.add(PlayMobEffectPackets.readUpdate(body));
            if(id==REMOVE)out.add(PlayMobEffectPackets.readRemove(body));
            if(id==HEALTH)out.add(PlayRespawnPackets.readHealth(body));
            if(id==METADATA)out.add(PlayEntityMetadata.read(body));
        }
        return new Visit(join,out,criteria);
    }

    private static void reject(Path root,boolean rejectAtJoin,String message)throws Exception {
        var player=root.resolve("players/data").resolve(PLAYER+".dat");
        var before=Files.readAllBytes(player);
        var peer=new Peer(rejectAtJoin);
        try(var world=SavedWorldStart.openWithPlayerPoseContinuity(root);
            var transport=Executors.newSingleThreadExecutor();
            var play=PreparedWorldPlay.prepareLocalRegeneration(world,ADMITTED,()->17,()->ENTITY,
                    (source,saved,joined,position)->PreparedWorldLifecycleTest.presentation(world,source,saved,joined,
                            position,null,false),()->true,ignored->{throw new AssertionError("rejected owner emitted an effect");})) {
            var running=transport.submit(()->{play.runLocal(peer);return null;});
            try {
                pumpToJoin(play,peer,running);
                running.get(5,TimeUnit.SECONDS);
                throw new AssertionError("unexpected prepared admission");
            } catch(ExecutionException failure) {
                if(!(failure.getCause() instanceof IOException io)||!io.getMessage().contains(message))throw failure;
            } finally { peer.allow.countDown();play.close(); }
            try(var next=world.reservePlayer(ADMITTED)){ /* failed admission released its reservation */ }
        }
        equal(true,Arrays.equals(before,Files.readAllBytes(player)));
        equal(List.of(),List.copyOf(peer.out));
    }

    private static void rejectClockComposition(Path root)throws Exception {
        var names=List.of(root.resolve("level.dat"),root.resolve("data/minecraft/world_clocks.dat"),
                root.resolve("players/data").resolve(PLAYER+".dat"));
        var old=new ArrayList<byte[]>();
        for(var path:names)old.add(Files.readAllBytes(path));
        var unused=new PreparedWorldPlay.LocalPeer() {
            public void acknowledgePreparedSpawn(){throw new AssertionError("unsupported composition began admission");}
            public void joined(PlayJoinBootstrap.Bootstrap bootstrap,List<byte[]> bodies){throw new AssertionError("joined");}
            public byte[] receive(){throw new AssertionError("received");}
            public void send(byte[] body){throw new AssertionError("sent");}
            public void stopReading(){throw new AssertionError("reader started");}
        };
        try {
            PreparedLocalService.runWithWorldTime(root,
                    world->PreparedWorldPlay.prepareLocalRegeneration(world,ADMITTED,()->17,()->ENTITY,
                            (source,saved,joined,position)->{throw new AssertionError("join activated");},
                            ()->true,ignored->{throw new AssertionError("regeneration ran");}),
                    unused,10,new TickRate(),(play,time)->{throw new AssertionError("clock advanced");});
            throw new AssertionError("unsupported clock and regeneration composition started");
        }catch(IOException refused){
            equal("prepared clock preview cannot share the regeneration owner",refused.getMessage());
        }
        for(int i=0;i<names.size();i++)equal(true,Arrays.equals(old.get(i),Files.readAllBytes(names.get(i))));
    }

    private static void pumpToJoin(PreparedWorldPlay play,Peer peer,Future<?> running)throws Exception {
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(peer.joined.getCount()!=0&&!running.isDone()&&System.nanoTime()<until){play.tick(0);Thread.sleep(1);}
        if(running.isDone())running.get();
        equal(0L,peer.joined.getCount());
    }

    private static PlayMobEffectPackets.Update effect(int duration){return new PlayMobEffectPackets.Update(ENTITY,9,1,duration,7);}
    private static Field tracked(float health){return new Field(9,new Decimal(health));}
    private static int id(String name){return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,name);}
    private static PlayerSaveFiles files(Path root)throws IOException{return new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());}

    private static void seed(Path root,MobEffects.Kind effect,int duration,float health,int foodTimer,boolean peaceful)
            throws Exception {
        SavedWorldStartTest.setUp(root);
        if(peaceful)peaceful(root);
        var active=new MobEffects.Active(effect,new MobEffects.Details(duration,1,true,true,true),List.of());
        var data=new CompoundTag(Map.of("Health",new FloatTag(health),"foodTickTimer",new IntTag(foodTimer),
                "active_effects",new ListTag(10,List.of(active.saved())),"FixtureExtra",new StringTag("retained"),
                "post_effects",new ListTag(8,List.of(new StringTag(POST.getFirst())))));
        files(root).save(PLAYER,PlayerSaveFiles.withPose(data,"minecraft:overworld",
                new SavedPlayerPosition.Position(8.5,64,8.5),new SavedPlayerPosition.Rotation(90,0)));
    }

    private static void peaceful(Path root)throws IOException {
        var old=LevelDatFile.readCurrent(root);
        var level=new LevelData(old.name(),0,new LevelData.Difficulty("peaceful",false,false),
                old.allowCommands(),old.time(),old.spawn(),old.initialized(),old.brands(),old.modded(),
                old.removedFeatures(),old.versionHistory(),old.player(),old.packs(),old.features());
        LevelDatFile.saveCurrent(root,level,20_402);
    }

    private static void checkSave(Path root,float health,int duration)throws IOException {
        var result=files(root).load(PLAYER).orElseThrow().data();
        equal(new FloatTag(health),result.children().get("Health"));
        equal(new StringTag("retained"),result.children().get("FixtureExtra"));
        equal(new ListTag(8,List.of(new StringTag(POST.getFirst()))),result.children().get("post_effects"));
        if(duration<0)equal(false,result.children().containsKey("active_effects"));
        else equal(duration,PlayerEffects.read(result).effects().getFirst().now().duration());
    }

    private static final class Peer implements PreparedWorldPlay.LocalPeer {
        final CountDownLatch joined=new CountDownLatch(1),allow=new CountDownLatch(1),reading=new CountDownLatch(1);
        final CountDownLatch eof=new CountDownLatch(1);
        final Queue<byte[]> out=new ConcurrentLinkedQueue<>();
        final boolean rejectAtJoin;
        List<byte[]> beforeChunks;
        Peer(boolean rejectAtJoin){this.rejectAtJoin=rejectAtJoin;}
        @Override public void acknowledgePreparedSpawn(){}
        @Override public void joined(PlayJoinBootstrap.Bootstrap bootstrap,List<byte[]> packets)throws IOException {
            if(rejectAtJoin)throw new IOException("fixture rejected join");
            beforeChunks=packets;
            joined.countDown();
            await(allow);
        }
        @Override public byte[] receive()throws IOException {reading.countDown();await(eof);return null;}
        @Override public void send(byte[] packet){out.add(packet);}
        @Override public void stopReading(){eof.countDown();}
        private static void await(CountDownLatch latch)throws IOException {
            try {if(!latch.await(10,TimeUnit.SECONDS))throw new IOException("fixture peer timed out");}
            catch(InterruptedException e){Thread.currentThread().interrupt();throw new IOException(e);}
        }
    }

    private static void equal(Object expected,Object actual){
        if(!Objects.equals(expected,actual))throw new AssertionError("expected "+expected+", got "+actual);
    }
}
