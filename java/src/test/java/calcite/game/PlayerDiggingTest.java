package calcite.game;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerDigging.Action;
import calcite.game.PlayerDigging.BreakOutcome;
import calcite.game.PlayerDigging.Cell;
import calcite.game.PlayerDigging.Equipment;
import calcite.game.PlayerDigging.Request;
import calcite.game.PlayerDigging.Result;
import calcite.game.PlayerDigging.Target;
import calcite.game.PlayerDigging.View;
import calcite.wire.PlayBlockActionPackets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalInt;

public final class PlayerDiggingTest {
    private static final BlockPos MAIN = new BlockPos(0, -60, 2);
    private static final BlockPos SECOND = new BlockPos(0, -60, 3);
    private static final BlockPos FAR = new BlockPos(30, -60, 2);
    private static final Cell AIR = new Cell(0, 0, 0, true, false);
    private static final Cell STONE = new Cell(1, 1, 1.5F, false, false);
    /** A mutable fixture record standing in for the sign and its block entity. */
    private static final Cell SIGN = new Cell(741, 9, 1, false, false);
    private static final Cell MASTER = new Cell(1223, 9, 1, false, true);
    private static final Mining.Tool WOOD = new Mining.Tool(List.of(new Mining.Rule(id -> id == 1, 2F, true)), 1, 1, true);

    public static void main(String[] args) throws Exception {
        Mining.Blocks mining = Mining.Blocks.builtin();
        gatingAndPrediction(mining);
        startFaceAbort(mining);
        cancellationPreservesOtherTarget(mining);
        cancelledSigns(mining);
        destroyRestrictions(mining);
        packetBridge(mining);
    }

    private static void gatingAndPrediction(Mining.Blocks mining) {
        Fixture w = new Fixture();
        var d = new PlayerDigging(w, mining);
        w.loaded = false;
        equal(Result.NOT_LOADED, d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 1)), "load gate");
        equal(List.of(), w.events, "not even a prediction ACK before load");
        equal(-1, d.snapshot().pendingAck(), "no pending ACK");
        w.loaded = true;
        d.receive(req(Action.START_DESTROY_BLOCK, FAR, 2));
        d.receive(req(Action.CHANGE_DESTROY_DIRECTION, MAIN, 4));
        d.receive(req(Action.CHANGE_DESTROY_DIRECTION, MAIN, 3));
        equal(4, d.snapshot().pendingAck(), "largest prediction sequence retained");
        equal(false, d.snapshot().destroying(), "out-of-reach start did not hit anything");
        equal(Result.HANDLED_WITH_NEGATIVE_SEQUENCE, d.receive(req(Action.CHANGE_DESTROY_DIRECTION, MAIN, -1)), "signed sequence outcome recorded after action");
        equal(4, d.snapshot().pendingAck(), "negative sequence does not replace ACK");
        equal(List.of("negative:-1"), w.events, "suppression without a second effect");
        d.beginNetworkTick();
        equal(List.of("negative:-1", "ack:4"), w.events, "ACK sent once at next tick");
        d.beginNetworkTick();
        equal(2, w.events.size(), "ACK not repeated");
        w.events.clear();
        equal(Result.DELEGATED, d.receive(req(Action.DROP_ITEM, MAIN, 9)), "inventory action delegated");
        equal(-1, d.snapshot().pendingAck(), "inventory action does not share an action ack");
        equal(List.of("other:DROP_ITEM"), w.events, "separate service called");
    }

    private static void startFaceAbort(Mining.Blocks mining) {
        Fixture w = new Fixture();
        var d = new PlayerDigging(w, mining);
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 1));
        equal(List.of("hit:" + MAIN, "stage:" + MAIN + ":0"), w.events, "attack precedes initial stone progress");
        equal(true, d.snapshot().destroying(), "starts normal dig");
        d.receive(new Request(Action.CHANGE_DESTROY_DIRECTION, MAIN, 11, 2));
        equal(5, d.snapshot().face(), "face uses 3d data modulo six");
        w.events.clear();
        for (int i = 1; i <= 4; i++) d.tickGameMode();
        equal(List.of("event:2019:5", "stage:" + MAIN + ":1", "event:2019:5", "event:2019:5",
                "stage:" + MAIN + ":2", "event:2020:5"), w.events, "stages update only as changed, fourth tick adds sound");
        w.events.clear();
        d.receive(req(Action.ABORT_DESTROY_BLOCK, FAR, 3));
        equal(false, d.snapshot().destroying(), "out-of-range abort can clear an active dig");
        equal(List.of("mismatch", "stage:" + MAIN + ":-1", "stage:" + FAR + ":-1"), w.events, "old cracks clear before mismatched target");
        w.events.clear();
        w.blocks.put(SECOND, AIR);
        d.receive(req(Action.START_DESTROY_BLOCK, SECOND, 4));
        equal(List.of("stage:" + SECOND + ":10"), w.events, "air's initial crack stage");
        d.tickGameMode();
        equal(List.of("stage:" + SECOND + ":10", "stage:" + SECOND + ":-1"), w.events, "air resets active progress on next tick");
        equal(-1, d.snapshot().lastStage(), "last stage reset");
    }

    // src/test/plugin_block_break.calx: a cancelled dig is not retried until a fresh start.
    private static void cancellationPreservesOtherTarget(Mining.Blocks mining) {
        var w = new Fixture();
        w.cancelled.add(MAIN);
        w.cancelled.add(SECOND);
        w.blocks.put(SECOND, new Cell(137, 9, 0, false, false));
        var d = new PlayerDigging(w, mining);
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 6));
        d.receive(req(Action.STOP_DESTROY_BLOCK, MAIN, 7));
        equal(true, d.snapshot().delayed(), "early stop schedules a delayed dig");
        w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, SECOND, 8));
        equal(true, d.snapshot().delayed(), "different immediate cancelled target does not disarm delayed one");
        equal(List.of(SECOND), w.attempts, "other target tried directly");
        for (int i = 0; i < 15; i++) d.tickGameMode();
        d.receive(req(Action.STOP_DESTROY_BLOCK, MAIN, 9));
        equal(false, d.snapshot().delayed(), "second STOP after threshold retires the matching delay");
        equal(true, d.snapshot().stopCancelled(), "same target's cancel latches old STOP");
        equal(List.of(SECOND, MAIN), w.attempts, "second stop reaches transaction once");
        for (int i = 0; i < 30; i++) d.tickGameMode();
        var copied = new PlayerDigging(w, mining);
        copied.restore(d.snapshot());
        copied.receive(req(Action.STOP_DESTROY_BLOCK, MAIN, 10));
        equal(List.of(SECOND, MAIN), w.attempts, "stale STOP is still blocked after restoration");
        copied.receive(req(Action.START_DESTROY_BLOCK, MAIN, 11));
        equal(false, copied.snapshot().stopCancelled(), "new tracked start clears guard");
        copied.receive(req(Action.STOP_DESTROY_BLOCK, MAIN, 12));
        for (int i = 0; i < 25; i++) copied.tickGameMode();
        equal(List.of(SECOND, MAIN, MAIN), w.attempts, "fresh dig can reach delayed completion");
        equal(List.of(false, false, true), w.delayed, "direct versus delayed callback");
    }

    // Mirrors the packet ordering assertions in src/test/plugin_block_break.calx::kept_signs.
    private static void cancelledSigns(Mining.Blocks mining) {
        for (boolean delay : List.of(false, true)) {
            Fixture w = new Fixture();
            w.blocks.put(MAIN, SIGN);
            w.cancelled.add(MAIN);
            w.speed = delay ? 3 : 1024;
            w.tool = null;
            var d = new PlayerDigging(w, mining);
            d.receive(req(Action.START_DESTROY_BLOCK, MAIN, delay ? 70 : 60));
            d.beginNetworkTick();
            if (delay) {
                d.tickGameMode();
                d.receive(req(Action.STOP_DESTROY_BLOCK, MAIN, 71));
                d.beginNetworkTick();
                for (int i = 0; i < 28; i++) d.tickGameMode();
            }
            List<String> changed = w.events.stream().filter(s -> s.startsWith("ack:") || s.startsWith("update:") || s.startsWith("entity:")).toList();
            equal(delay ? List.of("ack:70", "ack:71", "update:741", "entity:kept")
                    : List.of("update:741", "ack:60", "entity:kept"), changed, "cancelled sign order: delayed=" + delay);
            equal(List.of(MAIN), w.attempts, "sign was tried once");
            equal(SIGN, w.blocks.get(MAIN), "cancelled break retains sign");
        }
    }

    private static void destroyRestrictions(Mining.Blocks mining) {
        var w = new Fixture();
        var d = new PlayerDigging(w, mining);
        w.spawn = true;
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 1));
        equal(List.of("spawn"), w.events, "spawn protection sends message but no damage");
        w.spawn = false; w.border = false; w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 2));
        equal(List.of("update:1"), w.events, "border keeps authoritative visible block");
        w.border = true; w.mode = Mode.SPECTATOR; w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 3));
        equal(List.of("update:1"), w.events, "spectator restriction");
        w.mode = Mode.ADVENTURE; w.build = false; w.adventureBreak = false; w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 4));
        equal(List.of("update:1"), w.events, "adventure restriction");
        w.adventureBreak = true; w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 5));
        equal(true, d.snapshot().destroying(), "adventure predicate permits normal digging");
        w.mode = Mode.CREATIVE; w.instant = true; w.blocks.put(MAIN, MASTER); w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 6));
        equal(List.of("notify-block", "update:1223"), w.events, "protected game-master block resynchronized");
        w.permission = 2; w.debug = true; w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 7));
        equal(List.of("debug", "update:1223"), w.events, "debug stick chooses property but does not mine");
        w.debug = false; w.events.clear();
        d.receive(req(Action.START_DESTROY_BLOCK, MAIN, 8));
        equal(List.of(MAIN), w.attempts, "operator may break the block");
        equal(AIR, w.blocks.get(MAIN), "accepted immediate break commits");
        equal(true, PlayerDigging.shouldSeeDestruction(w.player(), view(new Vec3(31.9, -60, 2), 9, 0), MAIN), "nearby other player");
        equal(false, PlayerDigging.shouldSeeDestruction(w.player(), view(new Vec3(32, -60, 2), 9, 0), MAIN), "32 blocks is excluded");
        equal(false, PlayerDigging.shouldSeeDestruction(w.player(), view(new Vec3(1, -60, 2), 9, 1), MAIN), "other dimension excluded");
    }

    private static void packetBridge(Mining.Blocks mining) throws IOException {
        var w = new Fixture();
        var binding = new PlayDiggingBinding(new PlayerDigging(w, mining));
        var start = PlayBlockActionPackets.writeAction(new PlayBlockActionPackets.PlayerAction(0, MAIN.pack(), 2, 126));
        equal(Result.HANDLED, binding.receive(start), "wire action delivered to owner");
        binding.beginNetworkTick();
        equal(List.of("hit:" + MAIN, "stage:" + MAIN + ":0", "ack:126"), w.events, "wire action effects");
        equal(new PlayBlockActionPackets.Ack(126), PlayBlockActionPackets.readResponse(PlayDiggingBinding.ack(126)), "ack codec");
        equal(new PlayBlockActionPackets.Destruction(1, MAIN.pack(), 255),
                PlayBlockActionPackets.readResponse(PlayDiggingBinding.destruction(1, MAIN, -1)), "clear-crack codec");
        equal(new PlayBlockActionPackets.Update(MAIN.pack(), 1),
                PlayBlockActionPackets.readResponse(PlayDiggingBinding.blockUpdate(MAIN, 1)), "update codec");
        equal(new PlayBlockActionPackets.LevelEvent(2020, MAIN.pack(), 2, false),
                PlayBlockActionPackets.readResponse(PlayDiggingBinding.levelEvent(2020, MAIN, 2, false)), "crack sound event codec");
    }

    private static final class Fixture implements PlayerDigging.World {
        private boolean loaded = true, instant, debug, spawn, build = true, adventureBreak, border = true;
        private Mode mode = Mode.SURVIVAL;
        private int permission;
        private Mining.Tool tool = WOOD;
        private double speed = 1;
        private final Map<BlockPos, Cell> blocks = new HashMap<>(Map.of(MAIN, STONE, SECOND, STONE));
        private final List<BlockPos> attempts = new ArrayList<>();
        private final List<BlockPos> cancelled = new ArrayList<>();
        private final List<Boolean> delayed = new ArrayList<>();
        private final List<String> events = new ArrayList<>();
        @Override public View player() { return new View(1, 0, loaded, new Vec3(.5, -60, .5), PlayerPose.STANDING, 1, 4.5, mode, instant, build, permission); }
        @Override public Equipment equipment() {
            return new Equipment(true, tool, new Mining.Attributes() {
                @Override public double efficiency() { return 0; }
                @Override public double breakSpeed() { return speed; }
                @Override public double submergedSpeed() { return .2; }
            }, false, true, -1, -1, debug);
        }
        @Override public Cell state(int dim, BlockPos pos) { return blocks.getOrDefault(pos, AIR); }
        @Override public int maximumY(int dim) { return 319; }
        @Override public boolean spawnProtected(View player, BlockPos pos) { return spawn; }
        @Override public boolean withinBorder(View player, BlockPos pos) { return border; }
        @Override public boolean adventureCanBreak(View player, BlockPos pos, Cell cell) { return adventureBreak; }
        @Override public void spawnProtectionMessage(View player, BlockPos pos) { events.add("spawn"); }
        @Override public void hitBlock(View player, BlockPos pos, Cell state) { events.add("hit:" + pos); }
        @Override public void chooseDebugProperty(View player, BlockPos pos, Cell state) { events.add("debug"); }
        @Override public void blockUpdated(int dim, BlockPos pos) { events.add("notify-block"); }
        @Override public BreakOutcome breakBlock(Target t) {
            attempts.add(t.block());
            delayed.add(t.delayed());
            if (cancelled.contains(t.block())) return BreakOutcome.CANCELLED;
            blocks.put(t.block(), AIR);
            return BreakOutcome.BROKEN;
        }
        @Override public void sendUpdate(View player, BlockPos pos, int state) { events.add("update:" + state); }
        @Override public void sendAck(View player, int sequence) { events.add("ack:" + sequence); }
        @Override public void sendBlockEntity(View player, BlockPos pos) { events.add("entity:kept"); }
        @Override public void broadcastDestruction(View player, BlockPos pos, int stage) { events.add("stage:" + pos + ":" + stage); }
        @Override public void levelEvent(View player, int event, BlockPos pos, int data) { events.add("event:" + event + ":" + data); }
        @Override public void warnAbortMismatch(View player, BlockPos old, BlockPos given) { events.add("mismatch"); }
        @Override public void suppressNegativeSequence(View player, int sequence) { events.add("negative:" + sequence); }
        @Override public void otherPlayerAction(View player, Request r) { events.add("other:" + r.action()); }
        @Override public OptionalInt hiddenState(View player, int dim, BlockPos block) { return OptionalInt.empty(); }
    }

    private static View view(Vec3 feet, int id, int dim) {
        return new View(id, dim, true, feet, PlayerPose.STANDING, 1, 4.5, Mode.SURVIVAL, false, true, 0);
    }

    private static Request req(Action a, BlockPos p, int seq) { return new Request(a, p, 2, seq); }
    private static void equal(Object expected, Object actual, String label) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(label + ": expected " + expected + ", got " + actual);
    }
}
