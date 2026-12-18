package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 map delta, separate from world map rendering and per-player holding state. */
public final class PlayMapPackets {
    private static final int ID = id(CLIENTBOUND, "map_item_data");
    public static final int SIDE = 128;
    public static final int PIXELS = SIDE * SIDE;

    private PlayMapPackets() {}

    /** Raw network ID in the connection's map_decoration_type registry. Coordinates are half pixels. */
    public record Decoration(int type, byte x, byte y, byte rotation, Optional<NbtCodec.Tag> name) {
        public Decoration {
            if (type < 0) throw new IllegalArgumentException("negative map decoration registry ID");
            Objects.requireNonNull(name);
            if (name.isPresent() && !isText(name.orElseThrow()))
                throw new IllegalArgumentException("not a map decoration text component");
        }
    }

    /** Row-major bytes for one rectangle, with immutable ownership and checked plane geometry. */
    public record ColorPatch(int x, int y, int width, int height, byte[] colors) {
        public ColorPatch {
            Objects.requireNonNull(colors);
            if (!inside(x, y, width, height) || colors.length != width * height)
                throw new IllegalArgumentException("map color patch must fit the plane and length must equal area");
            colors = colors.clone();
        }
        @Override public byte[] colors() { return colors.clone(); }
        @Override public boolean equals(Object other) {
            return other instanceof ColorPatch p && x == p.x && y == p.y && width == p.width
                    && height == p.height && Arrays.equals(colors, p.colors);
        }
        @Override public int hashCode() {
            int h = 31 * (31 * (31 * x + y) + width) + height;
            return 31 * h + Arrays.hashCode(colors);
        }
        /** Apply just this rectangle to a caller-owned 128×128 pixel plane. */
        public void applyTo(byte[] plane) {
            if (plane.length != PIXELS) throw new IllegalArgumentException("map plane must be 128x128");
            for (int row = 0; row < height; row++) {
                System.arraycopy(colors, row * width, plane, (y + row) * SIDE + x, width);
            }
        }
    }

    /** Absent decorations leave old markers intact; a present empty list clears every marker. */
    public record Update(int mapId, byte scale, boolean locked, Optional<List<Decoration>> decorations,
                         Optional<ColorPatch> patch) {
        public Update {
            decorations = Objects.requireNonNull(decorations).map(List::copyOf);
            Objects.requireNonNull(patch);
        }
        public byte[] encode() throws IOException {
            var w = new PacketWriter().varInt(ID).varInt(mapId).u8(Byte.toUnsignedInt(scale)).bool(locked);
            w.bool(decorations.isPresent());
            if (decorations.isPresent()) {
                var values = decorations.orElseThrow();
                if (values.size() > (MAX_PAYLOAD - w.size()) / 5)
                    throw new ProtocolException("map decorations exceed wire budget");
                w.varInt(values.size());
                for (var decoration : values) {
                    w.varInt(decoration.type()).u8(Byte.toUnsignedInt(decoration.x()))
                            .u8(Byte.toUnsignedInt(decoration.y())).u8(Byte.toUnsignedInt(decoration.rotation()));
                    w.bool(decoration.name().isPresent());
                    if (decoration.name().isPresent()) w.raw(NbtCodec.writeNetwork(decoration.name().orElseThrow()));
                    if (w.size() > MAX_PAYLOAD) throw new ProtocolException("map decorations exceed wire budget");
                }
            }
            if (patch.isEmpty()) return finish(w.u8(0));
            var p = patch.orElseThrow();
            return finish(w.u8(p.width()).u8(p.height()).u8(p.x()).u8(p.y()).byteArray(p.colors, PIXELS));
        }
    }

    public static Update decode(byte[] bytes) throws IOException {
        var r = expect(bytes, ID);
        int id = r.varInt();
        byte scale = (byte)r.u8();
        boolean locked = r.bool();
        Optional<List<Decoration>> decorations = Optional.empty();
        if (r.bool()) {
            int count = count(r, MAX_PAYLOAD, 5);
            var markers = new ArrayList<Decoration>(Math.min(256, count));
            for (int i = 0; i < count; i++) {
                int type = r.varInt();
                if (type < 0) throw new ProtocolException("negative map decoration registry ID");
                byte x = (byte)r.u8(), y = (byte)r.u8(), rotation = (byte)r.u8();
                Optional<NbtCodec.Tag> name = Optional.empty();
                if (r.bool()) {
                    var tag = NbtCodec.readNetwork(r, NbtCodec.DEFAULT_LIMITS);
                    if (!isText(tag)) throw new ProtocolException("not a map decoration text component");
                    name = Optional.of(tag);
                }
                markers.add(new Decoration(type, x, y, rotation, name));
            }
            decorations = Optional.of(markers);
        }
        Optional<ColorPatch> patch = Optional.empty();
        int width = r.u8();
        if (width != 0) {
            int height = r.u8(), x = r.u8(), y = r.u8();
            if (!inside(x, y, width, height)) throw new ProtocolException("map color patch outside the pixel plane");
            int size = r.count(PIXELS);
            if (size != width * height) throw new ProtocolException("map color patch length does not equal area");
            patch = Optional.of(new ColorPatch(x, y, width, height, r.bytes(size)));
        }
        r.finish();
        return new Update(id, scale, locked, decorations, patch);
    }

    private static boolean inside(int x, int y, int w, int h) {
        return x >= 0 && y >= 0 && w >= 1 && h >= 1 && w <= SIDE && h <= SIDE && x <= SIDE - w && y <= SIDE - h;
    }
    private static boolean isText(NbtCodec.Tag tag) {
        return tag instanceof NbtCodec.StringTag || tag instanceof NbtCodec.CompoundTag
                || tag instanceof NbtCodec.ListTag;
    }
}
