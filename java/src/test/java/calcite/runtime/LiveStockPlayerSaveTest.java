package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.PlayMotionBinding;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.ConfigurationPackets;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.LoginPackets;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayJoinBootstrap;
import calcite.world.SavedWorldStart;
import calcite.world.SavedWorldStartTest;
import java.nio.file.Files;
import java.time.Clock;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class LiveStockPlayerSaveTest {
    private static final UUID PLAYER = new UUID(601, 515);
    private static final Result VERIFIED = new Result(new LoginPackets.Profile(PLAYER, "CloseFixture", List.of()),
            ConfigurationPackets.ClientInformation.defaults(), Optional.empty(), true);

    public static void main(String[] args) throws Exception {
        var world = Files.createTempDirectory("calcite-stock-player-motion");
        try {
            SavedWorldStartTest.setUp(world);
            var files = new PlayerSaveFiles(world.resolve("players/data"), Clock.systemUTC());
            var persisted = new CompoundTag(Map.of("Motion", vector(3, 2, 1), "OnGround", new ByteTag((byte)0),
                    "TicksFrozen", new IntTag(37), "FixtureExtra", new StringTag("retain")));
            files.save(PLAYER, PlayerSaveFiles.withPose(persisted, "minecraft:overworld",
                    new SavedPlayerPosition.Position(8.5, 64, 8.5), new SavedPlayerPosition.Rotation(90, 0)));
            visit(world, false, new Vec3(-0.0, .125, -.25), true);
            var first = files.load(PLAYER).orElseThrow().data().children();
            equal(vector(0,.125,-.25), first.get("Motion"));
            equal(new ByteTag((byte)1), first.get("OnGround"));
            equal(new IntTag(37), first.get("TicksFrozen"));

            visit(world, true, new Vec3(.5, 0, 0), false);
            var second = files.load(PLAYER).orElseThrow().data().children();
            equal(vector(.5,0,0), second.get("Motion"));
            equal(new ByteTag((byte)0), second.get("OnGround"));
            equal(null, second.get("TicksFrozen"));
            equal(new StringTag("retain"), second.get("FixtureExtra"));
        } finally {
            try (var tree = Files.walk(world)) {
                for (var entry : tree.sorted(Comparator.reverseOrder()).toList()) Files.delete(entry);
            }
        }
        System.out.println("Live stock player close and reconnect: saved motion, initial teleport, and respawn frost");
    }

    private static void visit(java.nio.file.Path path, boolean respawn, Vec3 velocity, boolean onGround) throws Exception {
        try (var world = SavedWorldStart.openWithPlayerPoseContinuity(path);
             var storage = Executors.newSingleThreadExecutor();
             var lease = world.reservePlayer(VERIFIED)) {
            var prepared = storage.submit(lease::prepare).get(5, TimeUnit.SECONDS);
            var placement = prepared.begin(VERIFIED, () -> 17);
            equal(PlayerPlacement.State.READY, placement.tick());
            var joined = placement.commit(() -> 481);
            var anchor = prepared.realmAnchor(VERIFIED, joined);
            var p = new Vec3(joined.position().x(), joined.position().y(), joined.position().z());
            var facing = new AuthoritativeMovement.Angles(joined.rotation().yaw(), joined.rotation().pitch());
            var physics = new AuthoritativeMovement.Physics(p, velocity, onGround, false, false, false, null, false);
            var motion = new AuthoritativeMovement.Snapshot(physics, facing, AuthoritativeMovement.Profile.SURVIVAL,
                    p, p, velocity, 10, 0, 0, false, 0, true, false);
            var close = new BoundedPlayTranscript.CloseInfo(BoundedPlayTranscript.CloseReason.OWNER_SHUTDOWN,
                    motion, Optional.empty(), Optional.of(anchor));
            var vitals = new StockPlayVitals(joined.savedData());
            if (respawn) {
                checkJoin(joined.savedData());
                vitals.revive(false);
            }
            lease.drainedLiveStock(VERIFIED, close, new PlayerInventory<>(), null, 0, vitals);
            storage.submit(() -> { lease.flush(); return null; }).get(5, TimeUnit.SECONDS);
        }
    }

    private static void checkJoin(CompoundTag saved) throws Exception {
        var feet = new Vec3(8.5,64,8.5);
        var facing = new AuthoritativeMovement.Angles(90,0);
        var body = SavedPlayerPosition.stockJoinMotion(COLLISION,feet,facing,saved);
        equal(new Vec3(0,.125,-.25), body.snapshot().physics().velocity());
        equal(true, body.snapshot().physics().onGround());

        var warp = body.teleport(feet,facing);
        var packet = PlayJoinBootstrap.readPosition(PlayMotionBinding.encodeTeleport(warp));
        equal(0.0, packet.dx()); equal(0.0, packet.dy()); equal(0.0, packet.dz());
        equal(0, packet.relativeFlags());
        equal(new Vec3(0,0,0), body.snapshot().physics().velocity());
        equal(true, body.snapshot().physics().onGround());
        equal(null, body.snapshot().physics().supportingBlock());
        equal(false, body.snapshot().loaded());
        equal(true, body.snapshot().awaitingTeleport());

        var coerced = SavedPlayerPosition.stockJoinMotion(COLLISION,feet,facing,new CompoundTag(Map.of(
                "OnGround",new FloatTag(-.5F),"Motion",vector(-10,10.0001,Double.NaN)))).snapshot().physics();
        equal(true, coerced.onGround());
        equal(new Vec3(-10,0,0), coerced.velocity());
        var notGrounded = SavedPlayerPosition.stockJoinMotion(COLLISION,feet,facing,new CompoundTag(Map.of(
                "OnGround",new IntTag(256),"Motion",new IntArrayTag(new int[]{1,2,3})))).snapshot().physics();
        equal(false, notGrounded.onGround());
        equal(new Vec3(0,0,0), notGrounded.velocity());
    }

    private static final AuthoritativeMovement.World COLLISION = new AuthoritativeMovement.World() {
        public AuthoritativeMovement.Physics simulate(AuthoritativeMovement.Snapshot at,Vec3 delta,boolean ground) {
            throw new AssertionError("join teleported before authoritative simulation");
        }
        public boolean boxFree(AuthoritativeMovement.Snapshot at,Aabb old) { return true; }
        public boolean collidesWithAnythingNew(AuthoritativeMovement.Snapshot at,Aabb old,Vec3 to) { return false; }
        public boolean noBlocksAround(AuthoritativeMovement.Snapshot at) { return true; }
    };

    private static ListTag vector(double x, double y, double z) {
        return new ListTag(6, List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }

    private static void equal(Object expected, Object got) {
        if (!java.util.Objects.equals(expected, got)) throw new AssertionError("expected " + expected + ", got " + got);
    }
}
