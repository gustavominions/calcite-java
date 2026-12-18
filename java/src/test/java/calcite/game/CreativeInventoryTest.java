package calcite.game;

import calcite.game.CreativeInventory.Outcome;
import calcite.game.CreativeInventory.Restoration;
import calcite.game.InventoryMenu.Open;
import calcite.wire.PlayContainerPackets.HashedStack;
import calcite.wire.PlayCreativeSlotPackets;
import calcite.wire.PlayCreativeSlotPackets.StackDecoder;
import calcite.wire.PlayCreativeSlotPackets.UnpatchedStack;
import calcite.wire.PlayCreativeSlotPackets.UnsupportedStack;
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
import java.util.Set;

public final class CreativeInventoryTest {
    private static final StackDecoder<UnpatchedStack> DECODER = PlayCreativeSlotPackets.unpatched(1686, 0);

    public static void main(String[] args) throws Exception {
        nativeCases();
        parsingAndAuthority();
        customAndSelectedReconciliation();
        dropBudgetAndSaveability();
        System.out.println("Creative inventory: 19 official 26.4.1 codec/listener cases and Calcite authority/order assertions.");
    }

    private static void nativeCases() throws Exception {
        var input = CreativeInventoryTest.class.getResourceAsStream("/calcite/game/creative-slot-native-26.4.1.tsv");
        int count = 0;
        try (var lines = new BufferedReader(new InputStreamReader(Objects.requireNonNull(input), StandardCharsets.UTF_8))) {
            for (String line; (line = lines.readLine()) != null; ) {
                if (line.isBlank() || line.startsWith("#")) continue;
                String[] r = line.split("\t");
                var owner = new Owner();
                owner.allowed = Boolean.parseBoolean(r[1]);
                owner.features = Boolean.parseBoolean(r[2]);
                var slots = new InventoryMenu<>(owner, 0);
                slots.initialize();
                short slot = Short.parseShort(r[3]);
                UnpatchedStack sent = stack(Integer.parseInt(r[4]));
                int budget = Integer.parseInt(r[5]);
                var creative = new CreativeInventory<>(owner, slots, DECODER, budget);
                byte[] nativeBody = HexFormat.of().parseHex(r[6]);
                equal(r[6], HexFormat.of().formatHex(PlayCreativeSlotPackets.writeUnpatched(slot, sent)), r[0] + " native bytes");
                var body = PlayCreativeSlotPackets.read(nativeBody);
                equal(slot, body.slot(), r[0] + " signed slot");
                equal(sent, PlayCreativeSlotPackets.decodeStack(body, DECODER), r[0] + " decoded stack");
                owner.trace.clear();
                Outcome result = creative.receive(nativeBody);
                String[] observations = r[7].split(":", 5);
                boolean changed = observations[4].contains("broadcast");
                if (changed) {
                    equal(Outcome.SET_SLOT, result, r[0] + " valid overwrite");
                    equal(List.of(), owner.corrections, r[0] + " prediction preserved before broadcasts");
                } else {
                    equal(false, result == Outcome.SET_SLOT, r[0] + " non-set outcome");
                }
                // The PIN also records local inventory bookkeeping; native equipment/drop callback
                // output deliberately omits the Java-only hand movement and effect flush markers.
                var nativeEffects = Arrays.stream(observations[4].split(",")).filter(
                        s -> s.startsWith("equip=") || s.startsWith("drop=")).toList();
                equal(nativeEffects, owner.effects, r[0] + " native equipment/drop effects");
                equal(observations[0] + ":" + observations[1] + ":" + observations[2] + ":" + observations[3],
                        show(owner.slot(20)) + ":" + show(owner.slot(36)) + ":" + show(owner.slot(45)) + ":" + creative.dropBudget(),
                        r[0] + " native slot values and drop budget");
                count++;
            }
        }
        equal(19, count, "native fixture count");
    }

    private static void parsingAndAuthority() throws Exception {
        Owner w = new Owner();
        w.allowed = false;
        var slots = new InventoryMenu<>(w, 0);
        slots.initialize();
        StackDecoder<UnpatchedStack> recording = r -> {
            w.trace.add("decode");
            return DECODER.read(r);
        };
        var creative = new CreativeInventory<>(w, slots, recording, 0);
        w.trace.clear();
        equal(Outcome.NOT_CREATIVE, creative.receive(request(36, 6)), "server-side authority only");
        equal(List.of("decode", "mark"), w.trace, "valid stack decoded before deciding mode, no world mutation");
        equal(stack(3), w.slot(36), "noncreative cannot overwrite armed slot");
        byte[] valid = request(36, 6);
        byte[] shortStack = Arrays.copyOf(valid, valid.length - 1);
        rejects(() -> creative.receive(shortStack), "invalid stack fails before authority decision");
        w.open = new Open(9, true);
        w.trace.clear();
        equal(Outcome.VIRTUAL_MENU_REFRESH, creative.receive(shortStack), "Calcite corrects a virtual menu without item decoding");
        equal(List.of("virtual:refresh"), w.trace, "virtual never opens the creative mutation path");
        w.open = null;
        w.ready = false;
        w.trace.clear();
        equal(Outcome.UNREADY, creative.receive(shortStack), "missing codecs skip stack work");
        equal(List.of(), w.trace, "unready sees no mutation or parse");
        w.ready = true;
        w.allowed = true;
        var unsupported = new CreativeInventory<>(w, slots, r -> { throw new UnsupportedStack("fixture component"); }, 0);
        w.trace.clear();
        equal(Outcome.UNSUPPORTED_STACK, unsupported.receive(valid), "unsupported trusted registry decoder refuses the entire edit");
        equal(List.of("unsupported:fixture component"), w.trace, "unsupported is not an empty stack or accepted projection");
        equal(stack(3), w.slot(36), "unsupported edit keeps existing content");
    }

    private static void customAndSelectedReconciliation() throws Exception {
        var w = new Owner();
        var menu = new InventoryMenu<>(w, 10);
        menu.initialize();
        var creative = new CreativeInventory<>(w, menu, DECODER, 0);
        w.trace.clear();
        equal(Outcome.SET_SLOT, creative.receive(request(36, 5)), "authorized selected slot");
        equal(List.of("mark", "hand:36", "set:36:5", "flush", "listener:36:5"), w.trace,
                "selected hand moves before the set; equip/event flush work precedes remote listeners");
        equal(11, menu.state(), "client prediction is learned with no redundant slot repair");
        w.trace.clear();
        w.projectedProtected = true;
        equal(Outcome.REFUSED_REPLACEMENT, creative.receive(request(36, 6)), "protected registry projection does not mutate the slot");
        equal(List.of("repair:12:36:5"), w.trace, "client view is corrected without replacing held stack");
        equal(Outcome.IGNORED_SLOT, creative.receive(request(-1, 6)), "protected projection cannot be dropped");
        equal(0, creative.dropBudget(), "protected projection does not spend drop budget");
        w.projectedProtected = false;
        w.heldProtected = true;
        w.trace.clear();
        equal(Outcome.REFUSED_REPLACEMENT, creative.receive(request(36, 0)), "cannot erase protected existing gear");
        equal(List.of("repair:13:36:5"), w.trace, "actual slot sent again");
        equal(stack(5), w.slot(36), "legitimate stack retained");
    }

    private static void dropBudgetAndSaveability() throws Exception {
        var w = new Owner();
        var menu = new InventoryMenu<>(w, 0);
        var creative = new CreativeInventory<>(w, menu, DECODER, 1480);
        w.fits = false;
        equal(Outcome.INVALID_STACK, creative.receive(request(-1, 5)), "Calcite entity-save depth");
        equal(1480, creative.dropBudget(), "rejected save target does not spend budget");
        w.fits = true;
        equal(Outcome.DROP_THROTTLED, creative.receive(request(-1, 5)), "exhausted budget");
        creative.tickDropBudget();
        equal(1479, creative.dropBudget(), "one owner network tick decays debt");
        equal(Outcome.DROPPED, creative.receive(request(-1, 5)), "next just-under-threshold drop is accepted");
        equal(1499, creative.dropBudget(), "each attempt costs 20 debt");
        equal(List.of("drop=5"), w.effects, "only one item drop reached the owner");
    }

    private static byte[] request(int slot, int count) { return PlayCreativeSlotPackets.writeUnpatched((short) slot, stack(count)); }
    private static UnpatchedStack stack(int n) { return n == 0 ? null : new UnpatchedStack(1, n); }
    private static int show(UnpatchedStack s) { return s == null ? 0 : s.count(); }

    @FunctionalInterface private interface Probe { void run() throws Exception; }
    private static void rejects(Probe action, String what) throws Exception {
        try { action.run(); }
        catch (ProtocolException expected) { return; }
        throw new AssertionError(what);
    }
    private static void equal(Object wanted, Object got, String context) {
        if (!Objects.equals(wanted, got)) throw new AssertionError(context + ": expected " + wanted + ", got " + got);
    }

    private static final class Owner implements CreativeInventory.World<UnpatchedStack> {
        final PlayerInventory<UnpatchedStack> inv = new PlayerInventory<>();
        final List<String> trace = new ArrayList<>(), effects = new ArrayList<>(), corrections = new ArrayList<>();
        boolean allowed = true, ready = true, features = true, projectedProtected, heldProtected, fits = true;
        Open open;
        Owner() { for (int slot : new int[]{20, 36, 45}) inv.setMenuSlot(slot, stack(3)); }
        @Override public boolean ready() { return ready; }
        @Override public void acted() { throw new AssertionError("creative changes are not normal clicks"); }
        @Override public UnpatchedStack slot(int n) { return inv.menuSlot(n); }
        @Override public UnpatchedStack carried() { return null; }
        @Override public void setSlot(int n, UnpatchedStack s) {
            if (n == 45) effects.add("equip=offhand:" + show(slot(n)) + ">" + show(s));
            trace.add("set:" + n + ":" + show(s));
            inv.setMenuSlot(n, s);
        }
        @Override public void setCarried(UnpatchedStack s) { throw new AssertionError("not cursor mutation"); }
        @Override public UnpatchedStack withCount(UnpatchedStack s, int n) { return new UnpatchedStack(s.item(), n); }
        @Override public int count(UnpatchedStack s) { return s.count(); }
        @Override public boolean sameStack(UnpatchedStack a, UnpatchedStack b) { return Objects.equals(a, b); }
        @Override public boolean sameComponents(UnpatchedStack a, UnpatchedStack b) { return a.item() == b.item(); }
        @Override public boolean mayPickup(int n) { return true; }
        @Override public boolean mayPlace(int n, UnpatchedStack s) { return true; }
        @Override public int itemMaximum(UnpatchedStack s) { return 64; }
        @Override public int slotMaximum(int n, UnpatchedStack s) { return 64; }
        @Override public HashedStack hashVisible(UnpatchedStack s) {
            return new HashedStack(s.item(), s.count(), Map.of(), Set.of());
        }
        @Override public boolean infiniteMaterials() { return allowed; }
        @Override public boolean creativeItemEnabled(UnpatchedStack s) { return features; }
        @Override public Open open() { return open; }
        @Override public int selectedHotbar() { return 0; }
        @Override public boolean fitsItemEntity(UnpatchedStack s) { return fits; }
        @Override public void handMoving() { trace.add("hand:36"); }
        @Override public void refreshVirtualMenu() { trace.add("virtual:refresh"); }
        @Override public void flushCreativeEffects() { trace.add("flush"); }
        @Override public void queueCreativeDrop(UnpatchedStack s) { effects.add("drop=" + show(s)); }
        @Override public boolean holdsUncreative(UnpatchedStack s) { return heldProtected; }
        @Override public Restoration<UnpatchedStack> restoreCreativeStack(UnpatchedStack s) {
            return new Restoration<>(s, projectedProtected);
        }
        @Override public UnpatchedStack markCreativeStack(UnpatchedStack s) { trace.add("mark"); return s; }
        @Override public void warnUnsupportedCreativeStack(String reason) { trace.add("unsupported:" + reason); }
        @Override public void warnCreativeDropRate() { trace.add("throttled"); }
        @Override public void inventoryChanged(int n, UnpatchedStack s) { trace.add("listener:" + n + ":" + show(s)); }
        @Override public void sendFull(int state, List<UnpatchedStack> slots, UnpatchedStack s) {}
        @Override public void sendSlot(int state, int n, UnpatchedStack s) {
            String event = "repair:" + state + ":" + n + ":" + show(s);
            trace.add(event);
            corrections.add(event);
        }
        @Override public void sendCursor(UnpatchedStack c) { throw new AssertionError("no cursor packet"); }
    }
}
