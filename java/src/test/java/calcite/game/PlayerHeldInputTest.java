package calcite.game;

import calcite.game.PlayerBlockUse.Hand;
import calcite.game.PlayerHeldInput.Amplifiers;
import calcite.game.PlayerHeldInput.Animation;
import calcite.game.PlayerHeldInput.Kind;
import calcite.game.PlayerHeldInput.Selection;
import calcite.game.PlayerHeldInput.SwingState;
import calcite.wire.NbtCodec;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayJoinPackets;
import calcite.wire.ProtocolException;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class PlayerHeldInputTest {
    public static void main(String[] args) throws Exception {
        nativePackets();
        upstreamPluginInputTranscript();
        hotbarStateAndInputGates();
        componentAndSwingState();
        System.out.println("Held input: 25 native wire fixtures, Calcite plugin transcript, and swing timing verified.");
    }

    private static void nativePackets() throws Exception {
        var file = PlayerHeldInputTest.class.getResourceAsStream("/calcite/game/held-input-native-26.4.1.tsv");
        int count = 0;
        try (var r = new BufferedReader(new InputStreamReader(Objects.requireNonNull(file), StandardCharsets.UTF_8))) {
            for (String line; (line = r.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                var row = line.split("\t");
                var label = row[0].split(":");
                byte[] body = HexFormat.of().parseHex(row[1]);
                byte[] written;
                switch (label[0]) {
                    case "swing" -> {
                        int eid = Integer.parseInt(label[1]);
                        int hand = Integer.parseInt(label[2]);
                        int kind = Integer.parseInt(label[3]);
                        int duration = Integer.parseInt(label[4]);
                        equal(new PlayHeldInputPackets.SwingAnimation(eid, hand, kind, duration),
                                PlayHeldInputPackets.readSwing(body), "native swing decode");
                        written = PlayHeldInputBinding.swing(eid, Hand.values()[hand], new Animation(Kind.values()[kind], duration));
                        rejects(() -> PlayHeldInputPackets.readSwing(Arrays.copyOf(body, body.length - 1)));
                        rejects(() -> PlayHeldInputPackets.readSwing(Arrays.copyOf(body, body.length + 1)));
                    }
                    case "held" -> {
                        int slot = Integer.parseInt(label[1]);
                        equal(slot, PlayJoinPackets.readHeldSlot(body), "native correction decode");
                        written = PlayHeldInputBinding.heldSlot(slot);
                    }
                    default -> {
                        PlayHeldInputPackets.Inbound expected = switch (label[0]) {
                            case "carried" -> new PlayHeldInputPackets.Carried(Short.parseShort(label[1]));
                            case "input" -> new PlayHeldInputPackets.Input(Integer.parseInt(label[1]));
                            case "punch" -> new PlayHeldInputPackets.Punch();
                            default -> throw new AssertionError("Unexpected fixture type " + label[0]);
                        };
                        equal(expected, PlayHeldInputPackets.read(body), "native inbound decode");
                        written = PlayHeldInputPackets.write(expected);
                        rejects(() -> PlayHeldInputPackets.read(Arrays.copyOf(body, body.length - 1)));
                        rejects(() -> PlayHeldInputPackets.read(Arrays.copyOf(body, body.length + 1)));
                    }
                }
                equal(row[1], HexFormat.of().formatHex(written), "native encode " + row[0]);
                count++;
            }
        }
        equal(25, count, "native fixtures");
    }

    // Exact event order and corrective slot from src/test/support/plugin_player_input_events.calx.
    private static void upstreamPluginInputTranscript() throws Exception {
        for (boolean hasPlugin : List.of(false, true)) {
            Owner owner = new Owner();
            owner.loaded = true;
            owner.listen = hasPlugin;
            owner.cancelSlot = 1;
            owner.slots[0] = "minecraft:stone";
            var binding = new PlayHeldInputBinding<>(new PlayerHeldInput<>(owner));
            for (var packet : List.of(new PlayHeldInputPackets.Input(32), new PlayHeldInputPackets.Punch(),
                    new PlayHeldInputPackets.Carried((short) 1), new PlayHeldInputPackets.Carried((short) 0),
                    new PlayHeldInputPackets.Punch(), new PlayHeldInputPackets.Carried((short) 2),
                    new PlayHeldInputPackets.Input(0), new PlayHeldInputPackets.Punch())) {
                binding.receive(PlayHeldInputPackets.write(packet));
            }
            equal(hasPlugin ? List.of("swing Steve true true", "slot 0 1", "swing Steve true true",
                    "slot 0 2", "swing Steve false false") : List.of(), owner.plugin, "native plugin transcript");
            equal(hasPlugin ? List.of(0) : List.of(), owner.corrections, "native correction availability");
            equal(2, owner.slot, "selected slot after sequence");
            equal(hasPlugin ? 1 : 3, owner.epoch, "only actual accepted slot changes advance hand epoch");
            equal(3, owner.resets, "all punches reset, including same-tick reentry");
            equal(3, owner.swings.size(), "swing state may restart at tick zero");
        }
    }

    private static void hotbarStateAndInputGates() {
        Owner owner = new Owner();
        owner.slots[0] = "main";
        owner.slots[7] = "other";
        owner.listen = true;
        owner.cancelSlot = 1;
        var input = new PlayerHeldInput<>(owner);
        input.input(0xa0);
        equal(List.of("raw:160"), owner.trace, "bytes stored raw pre-load without changing crouching");
        equal(false, owner.shift, "pre-load shift is not set");
        equal(160, owner.flags, "unknown bit is preserved in raw input");
        owner.trace.clear();
        equal(Selection.INVALID, input.select(-1), "negative slot");
        equal(Selection.INVALID, input.select(9), "slot outside hotbar");
        equal(List.of("warn:-1", "warn:9"), owner.trace, "invalid hotbar only warns");
        owner.trace.clear();
        equal(Selection.CANCELLED, input.select(1), "cancel event");
        equal(List.of("event:0:1", "send-slot:0", "acted"), owner.trace, "cancelled sends old slot before idle reset");
        owner.trace.clear();
        equal(Selection.SAME, input.select(0), "same slot accepted without event");
        equal(List.of("selected:0", "acted"), owner.trace, "same slot only records selection and activity");
        owner.trace.clear();
        equal(Selection.CHANGED, input.select(7), "slot can change even pre-load");
        equal(List.of("event:0:7", "epoch", "stop:0", "selected:7", "acted"), owner.trace,
                "epoch and stopping usage precede replacement selection");
        owner.trace.clear();
        owner.usingHand = Hand.OFF;
        equal(Selection.CHANGED, input.select(8), "offhand use survives slot change");
        equal(List.of("event:7:8", "epoch", "selected:8", "acted"), owner.trace, "no offhand stop");
        owner.trace.clear();
        owner.loaded = true;
        input.input(0x25);
        equal(List.of("raw:37", "acted", "shift:true"), owner.trace, "input order after load");
        equal(true, owner.shift, "shift flag active");
    }

    private static void componentAndSwingState() {
        equal(Animation.DEFAULT, Animation.fromComponent(null), "empty default");
        equal(Animation.DEFAULT, Animation.fromComponent(new NbtCodec.StringTag("stab")), "noncompound default");
        equal(new Animation(Kind.NONE, -2), Animation.fromComponent(comp("none", new NbtCodec.DoubleTag(-2.9))), "Java number narrowing");
        equal(new Animation(Kind.WHACK, 5), Animation.fromComponent(comp("other", new NbtCodec.LongTag(0x400000005L))), "long wraps low word");
        equal(new Animation(Kind.STAB, 6), Animation.fromComponent(comp("stab", new NbtCodec.StringTag("3"))), "wrong numeric type default");

        Owner owner = new Owner();
        owner.attack = comp("stab", new NbtCodec.IntTag(10));
        owner.interact = comp("none", new NbtCodec.IntTag(4));
        owner.effects = new Amplifiers(1, 3, 10);
        owner.listen = true;
        owner.pluginChangesAnimation = true;
        var input = new PlayerHeldInput<>(owner);
        check(input.punch(), "accepted before client loaded");
        equal(List.of("acted", "plugin-swing", "swing:MAIN:STAB:12:false", "reset"), owner.trace,
                "event precedes attack component resolution and tracker-only output");
        equal(new SwingState(true, 0, 8), input.snapshot(), "max haste/conduit modifies gating timer rather than packet duration");
        equal(List.of("swing Steve false false"), owner.plugin, "main-hand notification while unloaded");
        input.baseTickSwing();
        owner.trace.clear();
        check(!input.punch(), "punch blocked in first half");
        equal(List.of("acted", "plugin-swing", "reset"), owner.trace, "blocked punch still resets attack");
        owner.trace.clear();
        check(!input.swingAndReset(Hand.OFF, input.interactAnimation(Hand.OFF), true), "use swing blocked in first half");
        equal(List.of(), owner.trace, "blocked use does not reset tracker");
        for (int i = 1; i < 4; i++) input.baseTickSwing();
        equal(new SwingState(true, 4, 8), input.snapshot(), "half-duration boundary");
        check(!input.swingAndReset(Hand.OFF, input.interactAnimation(Hand.OFF), true), "half boundary inclusive");
        input.baseTickSwing();
        owner.effects = new Amplifiers(-1, -1, 1);
        check(input.swingAndReset(Hand.OFF, input.interactAnimation(Hand.OFF), true), "restarts after half");
        equal(List.of("swing:OFF:NONE:4:true", "reset"), owner.trace, "server interaction uses offhand original duration+self");
        equal(new SwingState(true, 0, 8), input.snapshot(), "fatigue lengthens local swing");
        var migrated = new PlayerHeldInput<>(owner);
        migrated.restore(input.snapshot());
        for (int i = 0; i <= 8; i++) migrated.baseTickSwing();
        equal(new SwingState(true, 9, 8), migrated.snapshot(), "expiry checks previous tick, not incremented tick");
        migrated.baseTickSwing();
        equal(new SwingState(false, 10, 8), migrated.snapshot(), "expiry happens only after prior count exceeds length");
        owner.removed = true;
        owner.trace.clear();
        check(migrated.swingAndReset(Hand.MAIN, Animation.DEFAULT, true), "removed player still starts local swing");
        equal(List.of("reset"), owner.trace, "removed player has no tracking output");
        equal(-2, new Amplifiers(7, -1, -1).modifySwingDuration(6), "native swing length is not clamped");
    }

    private static NbtCodec.CompoundTag comp(String type, NbtCodec.Tag duration) {
        return new NbtCodec.CompoundTag(Map.of("type", new NbtCodec.StringTag(type), "duration", duration));
    }

    private static void rejects(Throwing call) throws Exception {
        try { call.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError("packet length not rejected");
    }
    private static void check(boolean c, String message) { if (!c) throw new AssertionError(message); }
    private static void equal(Object want, Object got, String message) {
        if (!Objects.equals(want, got)) throw new AssertionError(message + ": expected " + want + ", got " + got);
    }
    @FunctionalInterface private interface Throwing { void run() throws Exception; }

    private static final class Owner implements PlayerHeldInput.World<String> {
        final String[] slots = new String[9];
        final List<String> plugin = new ArrayList<>(), trace = new ArrayList<>(), swings = new ArrayList<>();
        final List<Integer> corrections = new ArrayList<>();
        int slot, epoch, flags, resets, cancelSlot = -1;
        boolean loaded, shift, listen, removed, pluginChangesAnimation;
        Hand usingHand = Hand.MAIN;
        Amplifiers effects = Amplifiers.NONE;
        NbtCodec.Tag attack, interact;
        @Override public int selectedSlot() { return slot; }
        @Override public void selectSlot(int value) { slot = value; trace.add("selected:" + value); }
        @Override public void advanceHandEpoch() { epoch++; trace.add("epoch"); }
        @Override public Hand usedItemHand() { return usingHand; }
        @Override public void stopUsing() { trace.add("stop:" + slot); }
        @Override public boolean clientLoaded() { return loaded; }
        @Override public void rememberInput(int raw) { flags = raw; trace.add("raw:" + raw); }
        @Override public boolean sneaking() { return shift; }
        @Override public void setSneaking(boolean value) { shift = value; trace.add("shift:" + value); }
        @Override public void acted() { trace.add("acted"); }
        @Override public void resetAttackStrength() { resets++; trace.add("reset"); }
        @Override public int entityId() { return 128; }
        @Override public String markedHeld(Hand hand) { return hand == Hand.MAIN ? slots[slot] : null; }
        @Override public NbtCodec.Tag animationComponent(Hand hand, String key) {
            return key.equals(PlayerHeldInput.ATTACK_ANIMATION) ? attack : interact;
        }
        @Override public boolean removed() { return removed; }
        @Override public Amplifiers amplifiers() { return effects; }
        @Override public boolean listensForSlotChange() { return listen; }
        @Override public boolean cancelSlotChange(int from, int to) {
            plugin.add("slot " + from + " " + to);
            trace.add("event:" + from + ":" + to);
            return to == cancelSlot;
        }
        @Override public boolean listensForSwing() { return listen; }
        @Override public void playerSwing(Hand hand, boolean crouching, String held) {
            equal(Hand.MAIN, hand, "plugin punch hand");
            plugin.add("swing Steve " + (held != null) + " " + crouching);
            trace.add("plugin-swing");
            if (pluginChangesAnimation) attack = comp("stab", new NbtCodec.IntTag(12));
        }
        @Override public void warnInvalidSlot(int n) { trace.add("warn:" + n); }
        @Override public void sendHeldSlot(int n) { trace.add("send-slot:" + n); corrections.add(n); }
        @Override public void sendSwing(int entity, Hand hand, Animation a, boolean self) {
            equal(128, entity, "animation entity");
            String sent = "swing:" + hand + ":" + a.kind() + ":" + a.duration() + ":" + self;
            swings.add(sent);
            trace.add(sent);
        }
    }
}
