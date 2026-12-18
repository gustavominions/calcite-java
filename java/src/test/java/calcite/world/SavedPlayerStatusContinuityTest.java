package calcite.world;

import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.Vec3;
import calcite.runtime.*;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.*;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public final class SavedPlayerStatusContinuityTest {
    private static final UUID PLAYER = new UUID(501, 493);
    private static final Result VERIFIED = new Result(new LoginPackets.Profile(PLAYER, "VitalsPlayer", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);
    private static final String OVERWORLD = "minecraft:overworld";
    private static final int HEALTH = id("set_health"), XP = id("set_experience");

    private record Visit(List<PlayRespawnPackets.Health> health, List<PlayRespawnPackets.Experience> xp,int foodBeforeAck) {}

    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("calcite-peaceful-vitals");
        try {
            SavedWorldStartTest.setUp(root);
            var old = LevelDatFile.readCurrent(root);
            var peaceful = new LevelData(old.name(),0,new LevelData.Difficulty("peaceful",false,false),
                    old.allowCommands(),old.time(),old.spawn(),old.initialized(),old.brands(),old.modded(),
                    old.removedFeatures(),old.versionHistory(),old.player(),old.packs(),old.features());
            var files = new PlayerSaveFiles(root.resolve("players/data"),Clock.systemUTC());
            var data = new CompoundTag(Map.of("Health",new FloatTag(12F),"foodLevel",new IntTag(15),
                    "foodSaturationLevel",new FloatTag(0F),"foodExhaustionLevel",new FloatTag(4.5F),
                    "XpP",new FloatTag(.125F),"XpLevel",new IntTag(17),"XpTotal",new IntTag(1009),
                    "XpSeed",new IntTag(75),"FixtureExtra",new StringTag("retained")));
            var position = new SavedPlayerPosition.Position(8.5,64,8.5);
            var rotation = new SavedPlayerPosition.Rotation(90,0);
            files.save(PLAYER,PlayerSaveFiles.withPose(data,OVERWORLD,position,rotation));

            rejectNonPeaceful(root);
            LevelDatFile.saveCurrent(root,peaceful,20_402);

            Visit first = visit(root,20);
            equal(List.of(new PlayRespawnPackets.Health(12,15,0),new PlayRespawnPackets.Health(12,16,0),
                    new PlayRespawnPackets.Health(13,17,1)),first.health());
            equal(List.of(new PlayRespawnPackets.Experience(.125F,17,1009)),first.xp());
            equal(16,first.foodBeforeAck());
            var saved = files.load(PLAYER).orElseThrow().data().children();
            equal(new FloatTag(13),saved.get("Health"));
            equal(new IntTag(17),saved.get("foodLevel"));
            equal(new FloatTag(1),saved.get("foodSaturationLevel"));
            equal(new FloatTag(.5F),saved.get("foodExhaustionLevel"));
            equal(new IntTag(75),saved.get("XpSeed"));
            equal(new StringTag("retained"),saved.get("FixtureExtra"));

            Visit second = visit(root,1);
            equal(List.of(new PlayRespawnPackets.Health(13,17,1)),second.health());
            equal(first.xp(),second.xp());
            equal(saved,files.load(PLAYER).orElseThrow().data().children());
            Files.write(root.resolve("data/minecraft/game_rules.dat"),NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                    "data",new CompoundTag(Map.of("respawn_radius",new IntTag(0),
                            "natural_health_regeneration",new ByteTag((byte)0))))))));
            Visit disabled = visit(root,20);
            equal(second.health(),disabled.health());
            equal(second.xp(),disabled.xp());
            equal(17,disabled.foodBeforeAck());
            equal(saved,files.load(PLAYER).orElseThrow().data().children());
            // another route must not start interpreting the opt-in-only gamerule
            Files.write(root.resolve("data/minecraft/game_rules.dat"),NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of(
                    "DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION),
                    "data",new CompoundTag(Map.of("respawn_radius",new IntTag(0),
                            "natural_health_regeneration",new StringTag("unsupported"))))))));
            try(var ordinary = SavedWorldStart.open(root)) {
                equal("peaceful",ordinary.metadata().difficulty().name());
            }
            System.out.println("Saved player status: owner-ticked peaceful food and healing, exact Play updates, and vitals/XP preserved after save and rejoin.");
        } finally {
            try(var walk = Files.walk(root)) {
                for(var path : walk.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
    }

    private static void rejectNonPeaceful(Path root) throws Exception {
        try(var world = SavedWorldStart.openWithPlayerPoseContinuity(root)) {
            try(var lease = world.reservePlayer(VERIFIED)) {
                var prepared = lease.prepare();
                var placement = prepared.begin(VERIFIED,()->17);
                equal(PlayerPlacement.State.READY,placement.tick());
                try {
                    prepared.realmAnchorWithPlayerStatus(VERIFIED,placement.commit(()->788));
                    throw new AssertionError("hard survival must not receive passive peaceful vitals");
                } catch(ProtocolException expected) {
                    if(!expected.getMessage().contains("peaceful")) throw expected;
                }
            }
            try(var unused = world.reservePlayer(VERIFIED)) {
                // the failed opt-in did not leave a live, unflushable reservation
            }
        }
    }

    private static Visit visit(Path root,int playTicks) throws Exception {
        try(var world = SavedWorldStart.openWithPlayerPoseContinuity(root);
            var storage = Executors.newSingleThreadExecutor();
            var transport = Executors.newSingleThreadExecutor();
            var lease = world.reservePlayer(VERIFIED)) {
            var prepared = storage.submit(lease::prepare).get(10,TimeUnit.SECONDS);
            var placement = prepared.begin(VERIFIED,()->17);
            equal(PlayerPlacement.State.READY,placement.tick());
            var joined = placement.commit(()->788);
            var feet = new Vec3(joined.position().x(),joined.position().y(),joined.position().z());
            var motion = new AuthoritativeMovement(prepared.collision(VERIFIED,joined),feet,new AuthoritativeMovement.Angles(90,0));
            var warp = motion.teleport(feet,motion.snapshot().facing());
            var initial = motion.snapshot();
            var admission = prepared.realmAnchorWithPlayerStatus(VERIFIED,joined);
            var source = new SavedChunkViewSource(p -> Optional.empty(),1);
            var view = new PlayerChunkView(source,PlayerChunkView.Rate.vanilla(),PlayerChunkView.DEFAULT_BYTES_PER_TICK);
            var channel = new Channel();
            var finalClose = new AtomicReference<BoundedPlayTranscript.CloseInfo>();
            var play = new BoundedPlayTranscript(new BoundedPlayTranscript.Host() {
                @Override public BoundedPlayTranscript.Session open(Result auth)throws IOException {
                    return new BoundedPlayTranscript.Session(new PlayMotionBinding(motion,()->AuthoritativeMovement.Rules.DEFAULT,()->true),
                            view,source,2,1,initial,(r,p)->{},null,null,null,null,admission.anchor()).withPlayerStatus(admission.status());
                }
                @Override public void closed(Result auth,BoundedPlayTranscript.CloseInfo info)throws IOException {
                    lease.drained(auth,info);
                    if (!finalClose.compareAndSet(null,info)) throw new AssertionError("duplicate close");
                }
            },16,16,Duration.ofSeconds(5));
            var future = transport.submit(()->{play.run(VERIFIED,channel);return null;});
            long wait = System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
            while(!play.connected()&&System.nanoTime()<wait) Thread.sleep(1);
            if(!play.connected()) throw new AssertionError("Play transport did not start");
            long now = 0;
            int foodBeforeAck;
            try {
                int before = Math.min(10,playTicks);
                for(int tick=0;tick<before;tick++,now+=50) play.tick(now);
                equal(true,motion.snapshot().awaitingTeleport());
                equal(false,motion.snapshot().loaded());
                var checkpoint = admission.status().saved(admission.anchor(),new CompoundTag(Map.of())).children();
                foodBeforeAck = ((IntTag)checkpoint.get("foodLevel")).value();
                if(before<playTicks){
                    channel.in.add(PlayMovementPackets.write(new PlayMovementPackets.TeleportAccepted(warp.id(),feet.x(),feet.y(),feet.z(),90,0)));
                    channel.in.add(PlayMovementPackets.write(new PlayMovementPackets.PlayerLoaded()));
                    for(int tick=before;tick<playTicks;tick++,now+=50){
                        play.tick(now);
                        Thread.sleep(1);
                    }
                    if(motion.snapshot().awaitingTeleport()||!motion.snapshot().loaded())
                        throw new AssertionError("player did not load");
                }
            }finally{play.shutdownOnCoordinator();}
            future.get(10,TimeUnit.SECONDS);
            equal(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,finalClose.get().reason());
            storage.submit(()->{lease.flush();return null;}).get(10,TimeUnit.SECONDS);
            var health = new ArrayList<PlayRespawnPackets.Health>();
            var xp = new ArrayList<PlayRespawnPackets.Experience>();
            for (byte[] packet : channel.out) {
                int id = new PacketReader(packet).varInt();
                if (id == HEALTH) health.add(PlayRespawnPackets.readHealth(packet));
                if (id == XP) xp.add(PlayRespawnPackets.readExperience(packet));
            }
            return new Visit(health,xp,foodBeforeAck);
        }
    }

    private static int id(String name) {
        return PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,name);
    }

    private static final class Channel implements BoundedPlayTranscript.PacketChannel {
        private static final byte[] END=new byte[0];
        final LinkedBlockingQueue<byte[]> in = new LinkedBlockingQueue<>();
        final ConcurrentLinkedQueue<byte[]> out = new ConcurrentLinkedQueue<>();
        public byte[] receive()throws IOException {
            try {
                var packet = in.take();
                return packet == END ? null : packet;
            } catch(InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("fixture receive interrupted",e);
            }
        }
        public void send(byte[] body) { out.add(body); }
        public void stopReading() { in.offer(END); }
    }

    private static void equal(Object want,Object got) {
        if(!Objects.equals(want,got)) throw new AssertionError("expected "+want+", got "+got);
    }
}
