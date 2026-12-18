package calcite.wire;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned protocol 779 click prediction and incremental inventory repair bodies. */
public final class PlayContainerPackets {
    public static final int CLICK_ID = id(SERVERBOUND, "container_click");
    public static final int CLOSE_ID = id(SERVERBOUND, "container_close");
    private static final int CONTENT = id(CLIENTBOUND, "container_set_content");
    private static final int SLOT = id(CLIENTBOUND, "container_set_slot");
    private static final int CURSOR = id(CLIENTBOUND, "set_cursor_item");
    private static final int MAX_SLOTS = 128, MAX_COMPONENTS = 256;

    private PlayContainerPackets() {}

    public enum Input {
        PICKUP, QUICK_MOVE, SWAP, CLONE, THROW, QUICK_CRAFT, PICKUP_ALL;
        public static Input fromWire(int id) { return id >= 0 && id <= 6 ? values()[id] : PICKUP; }
    }

    public record Header(int container, int state, short slot, byte button, int rawInput) {
        public Input input() { return Input.fromWire(rawInput); }
    }
    public record Incoming(Header header, byte[] payload) {
        public Incoming { Objects.requireNonNull(header); payload = payload.clone(); }
        @Override public byte[] payload() { return payload.clone(); }
    }
    public record Bounds(int items, int components) {
        public Bounds {
            if (items < 0 || components < 0) throw new IllegalArgumentException("negative registry size");
        }
    }
    public record HashedStack(Integer item, int count, Map<Integer, Integer> added, Set<Integer> removed) {
        public static final HashedStack EMPTY = new HashedStack(null, 0, Map.of(), Set.of());
        public HashedStack {
            if (added.size() > MAX_COMPONENTS || removed.size() > MAX_COMPONENTS) throw new IllegalArgumentException("too many component hashes");
            added = Collections.unmodifiableMap(new LinkedHashMap<>(added));
            removed = Collections.unmodifiableSet(new LinkedHashSet<>(removed));
            added.forEach((k, v) -> { Objects.requireNonNull(k); Objects.requireNonNull(v); });
            removed.forEach(Objects::requireNonNull);
            if (item == null && (count != 0 || !added.isEmpty() || !removed.isEmpty())) {
                throw new IllegalArgumentException("empty hashed stack has no fields");
            }
        }
    }
    public record Predictions(Map<Short, HashedStack> slots, HashedStack carried) {
        public Predictions {
            Objects.requireNonNull(carried);
            if (slots.size() > MAX_SLOTS) throw new IllegalArgumentException("too many changed slots");
            slots = Collections.unmodifiableMap(new LinkedHashMap<>(slots));
            slots.forEach((k, v) -> { Objects.requireNonNull(k); Objects.requireNonNull(v); });
        }
    }
    /** Full stack encoding belongs to the registry owner, not the prediction format. */
    public interface StackCodec<S> {
        S read(PacketReader reader) throws ProtocolException;
        void write(PacketWriter writer, S value) throws ProtocolException;
    }
    public record SlotUpdate<S>(int container, int state, short slot, S stack) {}

    /** Complete server-owned content; null denotes an empty stack. */
    public record ContentUpdate<S>(int container, int state, List<S> slots, S cursor) {
        public ContentUpdate { slots = Collections.unmodifiableList(new ArrayList<>(slots)); }
    }

    public static <S> ContentUpdate<S> readContent(byte[] body, StackCodec<S> stacks) throws ProtocolException {
        var r = expect(body, CONTENT);
        int container = r.varInt(), state = r.varInt();
        int count = r.count(MAX_SLOTS);
        if (state < 0 || state > 0x7fff) throw new ProtocolException("container state outside 15-bit range");
        var slots = new ArrayList<S>(count);
        for (int i = 0; i < count; i++) slots.add(stacks.read(r));
        var out = new ContentUpdate<>(container, state, slots, stacks.read(r));
        r.finish();
        return out;
    }

    public static <S> byte[] writeContent(ContentUpdate<S> content, StackCodec<S> stacks) throws ProtocolException {
        if (content.slots().size() > MAX_SLOTS || content.state() < 0 || content.state() > 0x7fff) {
            throw new ProtocolException("container content outside bounds");
        }
        var w = new PacketWriter().varInt(CONTENT).varInt(content.container()).varInt(content.state()).varInt(content.slots().size());
        for (S stack : content.slots()) {
            stacks.write(w, stack);
            if (w.size() > MAX_PAYLOAD) throw new ProtocolException("container content exceeds wire budget");
        }
        stacks.write(w, content.cursor());
        return finish(w);
    }

    public static Incoming readHeader(byte[] body) throws ProtocolException {
        var r = expect(body, CLICK_ID);
        var header = new Header(r.varInt(), r.varInt(), r.i16(), (byte) r.u8(), r.varInt());
        return new Incoming(header, r.rest(MAX_PAYLOAD));
    }

    /** Decode registry-dependent predictions after the outer play dispatcher and readiness check. */
    public static Predictions readPredictions(byte[] body, Bounds bounds) throws ProtocolException {
        if (body.length > MAX_PAYLOAD) throw new ProtocolException("Click predictions exceed packet bounds");
        var r = new PacketReader(body);
        int n = count(r, MAX_SLOTS, "The expected number of elements must be nonnegative");
        var changed = new LinkedHashMap<Short, HashedStack>();
        for (int i = 0; i < n; i++) changed.put(r.i16(), readHash(r, bounds));
        HashedStack carried = readHash(r, bounds);
        r.finish();
        return new Predictions(changed, carried);
    }

    private static HashedStack readHash(PacketReader r, Bounds bounds) throws ProtocolException {
        if (!r.bool()) return HashedStack.EMPTY;
        int item = known(r.varInt(), bounds.items());
        int quantity = r.varInt();
        int n = count(r, MAX_COMPONENTS, null);
        var added = new LinkedHashMap<Integer, Integer>();
        for (int i = 0; i < n; i++) added.put(known(r.varInt(), bounds.components()), r.i32());
        n = count(r, MAX_COMPONENTS, null);
        var removed = new LinkedHashSet<Integer>();
        for (int i = 0; i < n; i++) removed.add(known(r.varInt(), bounds.components()));
        return new HashedStack(item, quantity, added, removed);
    }

    private static int count(PacketReader r, int max, String negative) throws ProtocolException {
        int n = r.varInt();
        if (n > max) throw new ProtocolException("io.netty.handler.codec.DecoderException: " + n + " elements exceeded max size of: " + max);
        if (n < 0) throw new ProtocolException("java.lang.IllegalArgumentException: " + (negative != null ? negative : "Illegal initial capacity: " + n));
        return n;
    }

    private static int known(int id, int n) throws ProtocolException {
        if (id < 0 || id >= n) throw new ProtocolException("java.lang.IllegalArgumentException: No value with id " + id);
        return id;
    }

    public static byte[] writeClick(Header h, Predictions p, Bounds bounds) throws ProtocolException {
        var w = new PacketWriter().varInt(CLICK_ID).varInt(h.container()).varInt(h.state())
                .i16(h.slot()).u8(Byte.toUnsignedInt(h.button())).varInt(h.rawInput()).varInt(p.slots().size());
        for (var e : p.slots().entrySet()) {
            w.i16(e.getKey());
            writeHash(w, e.getValue(), bounds);
        }
        writeHash(w, p.carried(), bounds);
        return finish(w);
    }

    private static void writeHash(PacketWriter w, HashedStack p, Bounds bounds) throws ProtocolException {
        w.bool(p.item() != null);
        if (p.item() == null) return;
        w.varInt(known(p.item(), bounds.items())).varInt(p.count()).varInt(p.added().size());
        for (var e : p.added().entrySet()) w.varInt(known(e.getKey(), bounds.components())).i32(e.getValue());
        w.varInt(p.removed().size());
        for (int key : p.removed()) w.varInt(known(key, bounds.components()));
    }

    public static int readClose(byte[] body) throws ProtocolException {
        var r = expect(body, CLOSE_ID);
        int container = r.varInt();
        r.finish();
        return container;
    }

    public static byte[] writeClose(int container) { return new PacketWriter(6).varInt(CLOSE_ID).varInt(container).toByteArray(); }

    public static <S> SlotUpdate<S> readSlot(byte[] body, StackCodec<S> stacks) throws ProtocolException {
        var r = expect(body, SLOT);
        var packet = new SlotUpdate<>(r.varInt(), r.varInt(), r.i16(), stacks.read(r));
        r.finish();
        return packet;
    }

    public static <S> byte[] writeSlot(SlotUpdate<S> packet, StackCodec<S> stacks) throws ProtocolException {
        var w = new PacketWriter().varInt(SLOT).varInt(packet.container()).varInt(packet.state()).i16(packet.slot());
        stacks.write(w, packet.stack());
        return finish(w);
    }

    public static <S> S readCursor(byte[] body, StackCodec<S> stacks) throws ProtocolException {
        var r = expect(body, CURSOR);
        S carried = stacks.read(r);
        r.finish();
        return carried;
    }

    public static <S> byte[] writeCursor(S stack, StackCodec<S> stacks) throws ProtocolException {
        var w = new PacketWriter().varInt(CURSOR);
        stacks.write(w, stack);
        return finish(w);
    }
}
