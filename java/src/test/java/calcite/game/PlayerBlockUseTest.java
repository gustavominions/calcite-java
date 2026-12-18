package calcite.game;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.game.PlayerBlockUse.BlockResult;
import calcite.game.PlayerBlockUse.Effects;
import calcite.game.PlayerBlockUse.Face;
import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerBlockUse.Hit;
import calcite.game.PlayerBlockUse.Interaction;
import calcite.game.PlayerBlockUse.Request;
import calcite.game.PlayerBlockUse.Result;
import calcite.game.PlayerBlockUse.Swing;
import calcite.game.PlayerBlockUse.Trigger;
import calcite.game.PlayerBlockUse.View;
import calcite.wire.PlayBlockUsePackets;
import calcite.wire.ProtocolException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.OptionalInt;

public final class PlayerBlockUseTest {
    private static final BlockPos CLICK = new BlockPos(0, -61, 1);
    private static final Stack STONE = new Stack("minecraft:stone", 2);
    private static final Stack WATER = new Stack("minecraft:water_bucket", 1);
    private static final Stack BUCKET = new Stack("minecraft:bucket", 1);
    private static final Stack BOTTLE = new Stack("minecraft:glass_bottle", 1);

    public static void main(String[] args) throws Exception {
        nativePackets();
        packetGates();
        limitsFromIssue14();
        pluginAndResync();
        blockDispatch();
        stackAndSoundOrder();
        spectators();
    }

    private static void nativePackets() throws Exception {
        var fixture = PlayerBlockUseTest.class.getResourceAsStream("/calcite/game/block-use-native-26.4.1.tsv");
        int checked = 0;
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(fixture), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var f = line.split("\t");
                var ids = f[0].split("-");
                int face = Integer.parseInt(ids[0]), hand = Integer.parseInt(ids[1]);
                var at = new BlockPos(30_000_000 - face, -64 + face, -30_000_000 + face);
                var expected = new PlayBlockUsePackets.UseItemOn(hand, at.pack(), face, 0.25F, 0.375F, 0.625F,
                        (face & 1) == 1, (face & 2) == 2, 125 + face + hand);
                byte[] nativeBody = HexFormat.of().parseHex(f[1]);
                equal(expected, PlayBlockUsePackets.read(nativeBody), "native decode " + f[0]);
                equal(f[1], HexFormat.of().formatHex(PlayBlockUsePackets.write(expected)), "native encode " + f[0]);
                fails(Arrays.copyOf(nativeBody, nativeBody.length - 1));
                fails(Arrays.copyOf(nativeBody, nativeBody.length + 1));
                checked++;
            }
        }
        equal(12, checked, "two hands x six native faces");
    }

    private static void fails(byte[] body) throws Exception {
        try { PlayBlockUsePackets.read(body); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError("incomplete or trailing body accepted");
    }

    private static void packetGates() throws Exception {
        Fixture w = new Fixture();
        var binding = new PlayBlockUseBinding<>(new PlayerBlockUse<>(w));
        w.loaded = false;
        equal(Result.NOT_LOADED, binding.receive(wire(CLICK, 1, 5)), "unloaded ignored");
        equal(List.of(), w.events, "no carried marker or prediction before load");
        w.loaded = true;
        equal(Result.NEGATIVE_SEQUENCE, binding.receive(wire(CLICK, 1, -1)), "negative rejected before click");
        equal(List.of("carry", "negative:-1"), w.events, "mark carried then sequence check");
        w.events.clear();
        w.enabled = false;
        equal(Result.DISABLED_ITEM, binding.receive(wire(CLICK, 1, 6)), "feature-flagged item");
        equal(List.of("carry", "ack:6"), w.events, "ACK enqueued before feature-gated return");
        w.enabled = true;
        w.events.clear();
        equal(Result.OUT_OF_REACH, binding.receive(wire(CLICK.offset(30, 0, 0), 1, 7)), "box distance gate");
        equal(List.of("carry", "ack:7"), w.events, "no world interaction out of reach");
        w.events.clear();
        var owner = new PlayerBlockUse<>(w);
        equal(Result.BAD_HIT, owner.receive(new Request(0, CLICK, 1, Float.NaN, 0, 0, false, false, 8)), "nonfinite cursor rejected");
        equal(List.of("carry", "ack:8", "bad"), w.events, "malformed hit cannot act");
        w.events.clear();
        equal(Result.BAD_HIT, owner.receive(new Request(0, CLICK, 1, Math.nextUp(1.5F), 0, 0, false, false, 9)), "strict hit cap");
        w.events.clear();
        var unusual = new PlayBlockUsePackets.UseItemOn(10, CLICK.pack(), -1, 1.5F, -0.5F, 0.5F, true, true, 7);
        equal(Result.PASS, binding.receive(PlayBlockUsePackets.write(unusual)), "exact 1 axis accepted; raw hand/face normalized");
        equal(Hand.MAIN, w.last.hand(), "out-of-range hand falls back to main");
        equal(Face.EAST, w.last.face(), "negative face wraps");
        equal(new Vec3(1.5, -61.5, 1.5), w.last.location(), "absolute, not clamped, hit");
        equal(true, w.last.inside(), "inside bit survives");
        equal(9, w.pendingAck, "predictive sink preserves maximum");
    }

    // Matches the chat-count and correction branches in src/test/issue14_10.calx.
    private static void limitsFromIssue14() {
        Fixture w = new Fixture();
        var owner = new PlayerBlockUse<>(w);
        w.awaiting = true;
        equal(Result.AWAITING_OR_OUTSIDE_BORDER, owner.receive(req(CLICK, 1)), "pending teleport gate");
        equal(List.of("carry", "ack:1", "acted", "refresh:0", "high:319", "update:0:-61:1", "update:0:-60:1", "events:0"),
                w.events, "awaiting sends exactly one notice and two corrections");
        w.awaiting = false;
        w.border = false;
        w.events.clear();
        equal(Result.AWAITING_OR_OUTSIDE_BORDER, owner.receive(req(CLICK, 1)), "border gate");
        equal(List.of("high:319"), limits(w), "outside border sends one notice");
        w.protectedArea = true;
        w.events.clear();
        equal(Result.PROTECTED, owner.receive(req(CLICK, 1)), "spawn protection wins before border");
        equal(List.of("carry", "ack:1", "acted", "refresh:0", "protected", "update:0:-61:1", "update:0:-60:1", "events:0"), w.events,
                "protected sends one notice and two corrections");
        w.protectedArea = false;
        w.border = true;
        w.main = STONE;
        w.feet = new Vec3(.5, 319, .5);
        BlockPos top = new BlockPos(0, 319, 1);
        w.events.clear();
        equal(Result.PASS, owner.receive(req(top, 1)), "failed block placement at top");
        equal(List.of("high:319", "high:319"), limits(w), "two top build notices");
        w.events.clear();
        w.main = WATER;
        w.placementReady = false;
        owner.receive(req(top, 1));
        equal(List.of("high:319", "high:319"), limits(w), "filled bucket is classified without placement tables");
        w.placementReady = true;
        w.events.clear();
        w.cool = true;
        owner.receive(req(top, 1));
        equal(List.of(), limits(w), "a bucket on cooldown is not a placement attempt");
        w.cool = false;
        w.main = STONE;
        w.events.clear();
        w.feet = new Vec3(.5, -63, .5);
        equal(Result.PASS, owner.receive(req(new BlockPos(0, -64, 1), 0)), "failed placement at bottom");
        equal(List.of("low:-64"), limits(w), "one bottom build notice");
        w.events.clear();
        w.feet = new Vec3(.5, 320, .5);
        equal(Result.ABOVE_LIMIT, owner.receive(req(top.offset(0, 1, 0), 1)), "click on actual overheight block");
        equal(List.of("carry", "ack:1", "acted", "refresh:0", "high:319"), w.events, "vertically illegal click does not resync");
        w.events.clear();
        w.feet = new Vec3(.5, -65, .5);
        equal(Result.BELOW_LIMIT, owner.receive(req(new BlockPos(0, -65, 1), 0)), "click on actual underheight block");
        equal(List.of("low:-64"), limits(w), "actual too low before dispatch");
    }

    private static void pluginAndResync() {
        Fixture w = new Fixture();
        var o = new PlayerBlockUse<>(w);
        w.hidden = true;
        equal(Result.HIDDEN, o.receive(req(CLICK, 2)), "hidden clicked state cannot run block logic");
        equal(List.of("carry", "ack:1", "update:0:-61:1", "update:0:-61:0", "events:0"), w.events, "owner corrects using its visible-state path");
        w.hidden = false;
        w.listens = true;
        w.cancelled = true;
        w.events.clear();
        equal(Result.PLUGIN_CORRECTION, o.receive(req(CLICK, 1)), "plugin refusal");
        equal(List.of("carry", "ack:1", "acted", "refresh:0", "plugin", "inventory", "update:0:-61:1", "update:0:-60:1", "events:0"),
                w.events, "cancelled block event resends inventory before visible blocks");
        w.events.clear();
        w.virtual = true;
        w.cancelled = false;
        w.pluginWrites = () -> w.dimension = 1;
        equal(Result.PLUGIN_CORRECTION, o.receive(req(CLICK, 1)), "plugin moves player to another level");
        equal(List.of("carry", "ack:1", "acted", "refresh:0", "plugin"), w.events, "virtual menu retained and no updates in old world");
        w.dimension = 0;
        w.virtual = false;
        w.events.clear();
        w.pluginWrites = () -> w.feet = new Vec3(100, 0, 100);
        equal(Result.PLUGIN_CORRECTION, o.receive(req(CLICK, 1)), "plugin relative move rechecks reach");
        equal(true, w.events.contains("inventory"), "normal inventory still resent on movement");
        equal(false, w.events.contains("prepare:false"), "never dispatched after invalidating reach");
    }

    private static void blockDispatch() {
        Fixture w = new Fixture();
        var o = new PlayerBlockUse<>(w);
        w.main = STONE;
        w.with = BlockResult.EMPTY;
        w.without = BlockResult.DONE;
        w.cool = true;
        w.regenerateState = true;
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "main hand gets fallback, even though its item is cooling");
        equal(List.of("prepare:false", "custom", "with:7", "without:8", "hand", "drops", "events:0", "DEFAULT_BLOCK_USE:null",
                "drops", "events:0", "ANY_BLOCK_USE:minecraft:stone/2", "swing:MAIN:false", "swing:MAIN:false"),
                w.events.subList(4, 17), "fall back to live block, default advancement, any-block advancement, predicted swings");
        w.events.clear();
        w.cool = false;
        w.off = BOTTLE;
        w.itemDone = true;
        equal(Result.CONSUMED, o.receive(new Request(1, CLICK, 1, .5F, .5F, .5F, false, false, 2)),
                "off hand does not execute fallback; held item can use");
        equal(false, w.events.stream().anyMatch(s -> s.startsWith("without")), "no empty-hand dispatch offhand");
        equal(true, w.events.contains("item:minecraft:glass_bottle/1"), "offhand item snapshot");
        w.events.clear();
        w.shift = true;
        w.main = null;
        equal(Result.PASS, o.receive(req(CLICK, 1)), "sneaking main empty but offhand holding suppresses block");
        equal(List.of("prepare:true", "hand"), w.events.subList(4, 6), "placement context still prepared");
        w.off = null;
        w.events.clear();
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "both hands empty while sneaking doesn't suppress");
        w.shift = false;
        w.main = STONE;
        w.events.clear();
        w.with = BlockResult.REFUSED;
        equal(Result.PASS, o.receive(req(CLICK, 1)), "block refuses click rather than passing item");
        equal(false, w.events.contains("hand"), "refused block stages nothing else");
        w.events.clear();
        w.with = BlockResult.PASS;
        w.custom = true;
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "custom callback overrides native template");
        equal(false, w.events.stream().anyMatch(s -> s.startsWith("with:")), "native block callback did not run");
        equal(true, w.events.contains("DEFAULT_BLOCK_USE:null"), "custom use is own-block use");
        w.events.clear();
        w.handAllowed = false;
        equal(Result.PASS, o.receive(req(CLICK, 1)), "refused hand effects do not fall through or trigger advancements");
        equal(false, w.events.stream().anyMatch(s -> s.endsWith("_BLOCK_USE:null")), "no advancement on refused hand effects");
    }

    private static void stackAndSoundOrder() {
        Fixture w = new Fixture();
        var o = new PlayerBlockUse<>(w);
        w.main = WATER;
        w.itemDone = true;
        w.afterBottles = true;
        w.forceSwing = true;
        w.itemMutation = new Stack("minecraft:water_bucket", 2);
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "held item succeeds");
        equal(List.of("item:minecraft:water_bucket/1", "drops", "events:0", "after:minecraft:water_bucket/1",
                "ITEM_USED_ON_BLOCK:minecraft:water_bucket/1", "drops", "events:0", "ANY_BLOCK_USE:minecraft:water_bucket/2",
                "swing:MAIN:true", "swing:MAIN:true", "update:0:-61:1", "update:0:-60:1", "events:0"),
                w.events.subList(8, w.events.size()), "event, component effect, original-stack advancement, authoritative swing and resync order");
        equal(BOTTLE, w.main, "item components can replace the hand after mutation");
        w.events.clear();
        w.forceSwing = false;
        w.afterBottles = false;
        w.itemMutation = null;
        w.main = WATER;
        w.with = BlockResult.DONE;
        w.blockReplaces = true;
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "block fills held item with no original stack remaining");
        equal(true, w.events.contains("ITEM_USED_ON_BLOCK:minecraft:water_bucket/1"), "item-used trigger initially captured original");
        equal(true, w.events.contains("ANY_BLOCK_USE:null"), "any block use uses empty original after replacement");
        equal(BUCKET, w.main, "actual selected item replaced");
    }

    private static void spectators() {
        Fixture w = new Fixture();
        w.mode = Mode.SPECTATOR;
        w.main = STONE;
        w.with = BlockResult.DONE;
        w.itemDone = true;
        w.menu = true;
        var o = new PlayerBlockUse<>(w);
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "spectator can open menu");
        equal(List.of("menu", "drops", "events:0", "ANY_BLOCK_USE:minecraft:stone/2",
                "update:0:-61:1", "update:0:-60:1", "events:0"), w.events.subList(4, w.events.size()), "quiet menu: no arm swings or standard block use");
        w.menu = false;
        w.portal = true;
        w.events.clear();
        equal(Result.CONSUMED, o.receive(req(CLICK, 1)), "spectator can use portal");
        equal(1, w.dimension, "portal changed world");
        equal(List.of("menu", "portal", "drops", "events:0", "ANY_BLOCK_USE:minecraft:stone/2",
                "update:0:-61:1", "update:0:-60:1", "events:0"), w.events.subList(4, w.events.size()), "final updates still read original level");
        w.events.clear();
        w.demo = true;
        equal(Result.PASS, o.receive(req(CLICK, 1)), "expired demo bypasses block/menu/portal");
        equal(false, w.events.contains("menu"), "none of the gamemode callbacks ran");
    }

    private static List<String> limits(Fixture w) {
        return w.events.stream().filter(e -> e.startsWith("high:") || e.startsWith("low:")).toList();
    }

    private static Request req(BlockPos p, int face) {
        return new Request(0, p, face, .5F, .5F, .5F, false, false, 1);
    }

    private static byte[] wire(BlockPos p, int face, int sequence) {
        return PlayBlockUsePackets.write(new PlayBlockUsePackets.UseItemOn(0, p.pack(), face, .5F, .5F, .5F, false, false, sequence));
    }

    private static void equal(Object expected, Object got, String what) {
        if (!Objects.equals(expected, got)) throw new AssertionError(what + " expected " + expected + "; got " + got);
    }

    private record Stack(String id, int count) {
        @Override public String toString() { return id + "/" + count; }
    }

    private static final class Fixture implements PlayerBlockUse.World<Stack, Integer> {
        final List<String> events = new ArrayList<>();
        boolean loaded = true, enabled = true, awaiting, border = true, protectedArea, placementReady = true, hidden,
                listens, cancelled, virtual, shift, cool, regenerateState, itemDone, custom, handAllowed = true,
                afterBottles, forceSwing, blockReplaces, menu, portal, demo;
        Vec3 feet = new Vec3(.5, -60, .5);
        Mode mode = Mode.CREATIVE;
        Run pluginWrites = () -> {};
        int dimension, state = 7, pendingAck = -1;
        BlockResult with = BlockResult.PASS, without = BlockResult.PASS;
        Stack main, off, itemMutation;
        Hit last;

        @Override public View player() { return new View(dimension, loaded, feet, PlayerPose.STANDING, 1, 4.5,
                mode, awaiting, shift, virtual); }
        @Override public Stack held(Hand hand) { return hand == Hand.MAIN ? main : off; }
        @Override public OptionalInt blockAt(int d, BlockPos at) { return OptionalInt.of(state); }
        @Override public int minimumY(int d) { return -64; }
        @Override public int maximumY(int d) { return 319; }
        @Override public String itemId(Stack s) { return s.id(); }
        @Override public boolean blockItem(Stack s) { return STONE.equals(s); }
        @Override public boolean enabled(Stack s, int d) { return enabled; }
        @Override public boolean placementReady() { return placementReady; }
        @Override public boolean hidden(int d, BlockPos at) { return hidden; }
        @Override public boolean spawnProtected(int d, BlockPos pos) { return protectedArea; }
        @Override public boolean withinBorder(int d, BlockPos pos) { return border; }
        @Override public boolean listensForInteraction() { return listens; }
        @Override public boolean interactionCancelled(Hit hit) {
            events.add("plugin");
            pluginWrites.run();
            return cancelled;
        }
        @Override public boolean cooling(Stack s) { return cool; }
        @Override public boolean demoOver() { return demo; }
        @Override public void acknowledge(int n) { pendingAck = Math.max(pendingAck, n); events.add("ack:" + n); }
        @Override public void markCarried() { events.add("carry"); }
        @Override public void suppressNegativeSequence(int n) { events.add("negative:" + n); }
        @Override public void warnBadHit(Hit hit) { events.add("bad"); }
        @Override public void acted() { events.add("acted"); }
        @Override public void refreshEntityPlacement(int d) { events.add("refresh:" + d); }
        @Override public void buildLimit(boolean high, int n) { events.add((high ? "high:" : "low:") + n); }
        @Override public void spawnProtectionMessage(BlockPos pos) { events.add("protected"); }
        @Override public void sendInventory() { events.add("inventory"); }
        @Override public boolean openSpectatorMenu(Hit hit, int state) { events.add("menu"); return menu; }
        @Override public boolean useSpectatorPortal(Hit hit, int state) {
            events.add("portal");
            if (portal) dimension = 1;
            return portal;
        }
        @Override public Integer preparePlacement(Interaction<Stack> click) {
            last = click.hit();
            events.add("prepare:" + click.suppressed());
            return click.state();
        }
        @Override public boolean customBlockUse(Interaction<Stack> click, Integer p, Effects<Stack> e) {
            events.add("custom");
            return custom;
        }
        @Override public BlockResult useWithItem(Interaction<Stack> click, Integer p, Effects<Stack> e) {
            events.add("with:" + click.state());
            if (regenerateState) state++;
            return with;
        }
        @Override public BlockResult useWithoutItem(Interaction<Stack> click, Integer p, Effects<Stack> e) {
            events.add("without:" + click.state());
            return without;
        }
        @Override public boolean applyHandEffects(Interaction<Stack> click, Integer p, Effects<Stack> e) {
            events.add("hand");
            if (blockReplaces) {
                e.replace(null);
                main = BUCKET;
            }
            return handAllowed;
        }
        @Override public boolean useItem(Interaction<Stack> click, Integer p, Effects<Stack> e) {
            events.add("item:" + click.held());
            if (forceSwing) e.serverSwing();
            if (itemMutation != null) main = itemMutation;
            return itemDone;
        }
        @Override public void afterItemUse(Hand hand, Stack original) {
            events.add("after:" + original);
            if (afterBottles) main = BOTTLE;
        }
        @Override public void sendBlockIn(int d, BlockPos p) { events.add("update:" + d + ":" + p.y() + ":" + p.z()); }
        @Override public void makeDrops() { events.add("drops"); }
        @Override public void flushLevelEvents(int d) { events.add("events:" + d); }
        @Override public void trigger(Trigger kind, BlockPos at, Stack s) { events.add(kind + ":" + s); }
        @Override public void swingAndReset(Hand hand, Swing swing, boolean self) { events.add("swing:" + hand + ":" + self); }
    }

    private interface Run { void run(); }
}
