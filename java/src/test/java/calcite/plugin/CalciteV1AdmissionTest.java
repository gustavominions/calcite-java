package calcite.plugin;

import calcite.runtime.RegionLayout;
import calcite.runtime.RegionScheduler;
import calcite.wire.LoginPackets;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

public final class CalciteV1AdmissionTest {
    private static final long WORLD = 0x0300_0001_0000_0000L, OTHER_WORLD = WORLD + 1;
    private static final long A = 0x0100_0003_0000_0007L, B = A + 1, DEPARTING = A + 2, DIFFERENT_WORLD = A + 3;
    private static final long CON_A = 0x0900_0003_0000_0007L, CON_B = CON_A + 1;
    private static final long CON_JOIN = CON_A + 9, JOINING = A + 9;
    private static final CalciteV1ChunkView.World OVERWORLD = new CalciteV1ChunkView.World(WORLD, "minecraft:overworld", 0);
    private static final byte[] LOCATION = HexFormat.of().parseHex("00000000010000030000000000000a4000000000000050c0000000000000008000803343000044c1");
    private static final long CURRENT = CalciteV1AdmissionView.CURRENT_CONNECTION;
    private static final CalciteV1PlayerView.Identity IDENTITY = new CalciteV1PlayerView.Identity(A, "Alice", new UUID(1, 2));
    private CalciteV1AdmissionTest() {}

    public static void main(String[] args) {
        var visited = new AtomicInteger();
        try (var scheduler = new RegionScheduler<Void>(2)) {
            for (int i = 0; i < 2; i++) scheduler.tick(new RegionScheduler.Work<>() {
                @Override public void packets(RegionScheduler.Turn<Void> turn) {}
                @Override public void global(List<RegionScheduler.Escalation<Void>> ordered, RegionLayout.Snapshot snapshot) {}
                @Override public void world(RegionScheduler.Turn<Void> turn) {
                    if (turn.actor() == 0) return;
                    visited.incrementAndGet();
                    long ownerA = turn.layout().regionOfPlayer(1);
                    long ownerB = turn.layout().regionOfPlayer(2);
                    var entries = List.of(player(A, WORLD, ownerA, false), player(B, WORLD, ownerB, false),
                            player(DEPARTING, WORLD, ownerA, true), player(DIFFERENT_WORLD, OTHER_WORLD, ownerA, false));
                    var view = new CalciteV1PlayerView(entries, List.of(), null, List.of(), null, null);
                    var admission = new CalciteV1AdmissionView(CalciteV1AdmissionView.Region.forTurn(turn, OVERWORLD), null);
                    var region = token(CalciteV1.Scope.REGION);
                    try (var core = core(region, view, admission)) {
                        var memory = new byte[128];
                        eq(-2, core.dispatch(31, region, memory, WORLD, -1, 12));
                        eq(-1, core.dispatch(31, region, memory, A, -1, 12));
                        eq(-3, core.dispatch(31, region, memory, A | (1L << 34), 0, 40));
                        eq(-11, core.dispatch(31, region, memory, DIFFERENT_WORLD, 0, 40));
                        eq(-3, core.dispatch(38, region, memory, DEPARTING, 0));
                        eq(0, core.dispatch(38, region, memory, A, 0)); // identity link is directory-wide, not local
                        word(CON_A, memory, 0);
                        if (turn.actor() == ownerA) {
                            eq(-11, core.dispatch(31, region, memory, B, 0, 40));
                            eq(-11, core.dispatch(33, region, memory, B, 0));
                            eq(-11, core.dispatch(36, region, memory, B, 0, 40));
                            eq(40, core.dispatch(31, region, memory, A, -1, 0));
                            eq(40, core.dispatch(135, region, memory, 0, 40));
                            if (!Arrays.equals(LOCATION, Arrays.copyOf(memory, 40))) throw new AssertionError("location wire order");
                            eq(40, core.dispatch(31, region, memory, DEPARTING, 0, 40)); // quit still sees its saved state
                            eq(0, core.dispatch(33, region, memory, A, 124));
                            eq(3, ByteBuffer.wrap(memory).order(ByteOrder.LITTLE_ENDIAN).getInt(124));
                            eq(5, core.dispatch(36, region, memory, DEPARTING, 0, 40));
                            eq(1, core.dispatch(29, region, memory, DEPARTING));
                        } else eq(-11, core.dispatch(31, region, memory, A, 0, 40));
                    }
                }
                @Override public RegionScheduler.Placement barrier() {
                    return new RegionScheduler.Placement(List.of(new RegionLayout.Player(1, 0, 0, 0, 2, 0),
                            new RegionLayout.Player(2, 0, 50, 50, 2, 1)), List.of());
                }
            });
        }
        eq(2, visited.get());
        var mem = new byte[128];
        var net = token(CalciteV1.Scope.NET);
        var configuration = new CalciteV1AdmissionView.Net(CON_JOIN, 3);
        var profile = new LoginPackets.Profile(new UUID(7, 8), "Joiner", List.of());
        var self = configuration.configuringPeer(profile);
        if (self.handle() != JOINING || !self.uuid().equals(profile.id()) || !self.name().equals(profile.name()))
            throw new AssertionError("trusted profile binding changed identity");
        var pending = new CalciteV1PlayerView(null, List.of(), null, List.of(), self, null);
        var playerView = new CalciteV1PlayerView(List.of(), List.of(), List.of(player(A, WORLD, 1, false)),
                List.of(), null, null);
        try (var joining = core(net, pending, new CalciteV1AdmissionView(null, configuration));
                var play = core(net, playerView, new CalciteV1AdmissionView(null, new CalciteV1AdmissionView.Net(CON_A, 4)));
                var absent = core(net, playerView, null)) {
            eq(0, joining.dispatch(38, net, mem, JOINING, 120)); word(CON_JOIN, mem, 120);
            eq(-6, joining.dispatch(38, net, mem, A, 120));
            eq(-6, joining.dispatch(174, net, mem, CURRENT, 120));
            eq(-3, joining.dispatch(174, net, mem, CON_A, 120)); // mismatch wins over configuration state
            eq(-6, absent.dispatch(174, net, mem, CURRENT, 120));
            eq(-1, play.dispatch(174, net, mem, CURRENT, 121));
            eq(-2, play.dispatch(174, net, mem, A, 121));
            eq(-3, play.dispatch(174, net, mem, CON_B, 120));
            eq(-3, play.dispatch(174, net, mem, CURRENT + 1, 120)); // only exact generation-zero sentinel
            eq(0, play.dispatch(174, net, mem, CURRENT, 120)); word(A, mem, 120);
            eq(0, play.dispatch(174, net, mem, CON_A, 120)); word(A, mem, 120);
            eq(5, play.dispatch(36, net, mem, A, 0, 40)); // NET locale does not require local actor
        }
        var region = token(CalciteV1.Scope.REGION);
        var subject = new CalciteV1PlayerView.PermissionSubject(A, IDENTITY.uuid(),
                new CalciteV1AdmissionView.Location(WORLD, 3.25, -64, -0.0, 179.5f, -12.25f), 2);
        var restricted = new CalciteV1PlayerView(null, List.of(), null, List.of(), null, subject);
        try (var permission = core(region, restricted, null); var absent = core(region, null, null)) {
            eq(40, permission.dispatch(31, region, mem, A, 0, 40));
            eq(-3, permission.dispatch(31, region, mem, B, 0, 40));
            eq(0, permission.dispatch(33, region, mem, A, 0));
            eq(2, ByteBuffer.wrap(mem).order(ByteOrder.LITTLE_ENDIAN).getInt());
            eq(-6, permission.dispatch(36, region, mem, A, 0, 40));
            eq(-6, permission.dispatch(38, region, mem, A, 0));
            eq(-4, absent.dispatch(31, region, mem, A, 0, 40));
            eq(-5, absent.dispatch(174, region, mem, CON_A, 0));
        }
        System.out.println("CalciteV1AdmissionTest: ok (accepted peer, play-only mapping, departing, actual owner checks)");
    }

    private static CalciteV1PlayerView.Player player(long raw, long world, long region, boolean departing) {
        var id = raw == A ? IDENTITY : new CalciteV1PlayerView.Identity(raw, "Fixture", new UUID(2, raw));
        return new CalciteV1PlayerView.Player(id, world, 3.25, -64, -0.0, 3, 50,
                new CalciteV1PlayerView.WireName(new byte[0], 0), 0, region, 179.5f, -12.25f, "pt_BR", departing);
    }
    private static CalciteV1.ContextToken token(CalciteV1.Scope scope) { return CalciteV1.ContextToken.make(scope, false, 4, 0); }
    private static CalciteV1Core core(CalciteV1.ContextToken token, CalciteV1PlayerView player, CalciteV1AdmissionView admission) {
        return new CalciteV1Core(new CalciteV1.Invocation(token, 0, 1), "admission-fixture", new byte[0], new byte[0], null, null, null, player, admission);
    }
    private static void word(long expected, byte[] data, int off) {
        if (ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).getLong(off) != expected) throw new AssertionError("wire handle differs");
    }
    private static void eq(int expected, int actual) { if (expected != actual) throw new AssertionError("expected " + expected + " got " + actual); }
}
