package calcite.wire;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.MAX_STRING;
import static calcite.wire.PlayPacketSupport.finish;
import static calcite.wire.PlayPacketSupport.id;
import static calcite.wire.PlayPacketSupport.reader;

/** Protocol 779 scoreboard messages, independent of storage, score calculations, and owners. */
public final class PlayScoreboardPackets {
    private static final int OBJECTIVE = id(CLIENTBOUND, "set_objective");
    private static final int DISPLAY = id(CLIENTBOUND, "set_display_objective");
    private static final int SCORE = id(CLIENTBOUND, "set_score");
    private static final int RESET = id(CLIENTBOUND, "reset_score");

    private PlayScoreboardPackets() {}

    public sealed interface Packet permits SetObjective, SetDisplayObjective, SetScore, ResetScore {
        byte[] encode() throws IOException;
    }

    public enum Render { INTEGER, HEARTS }
    /** Ordinals are protocol 779 IDs. Team slots follow team-color IDs, not RGB order. */
    public enum DisplaySlot {
        LIST, SIDEBAR, BELOW_NAME, TEAM_BLACK, TEAM_DARK_BLUE, TEAM_DARK_GREEN, TEAM_DARK_AQUA,
        TEAM_DARK_RED, TEAM_DARK_PURPLE, TEAM_GOLD, TEAM_GRAY, TEAM_DARK_GRAY, TEAM_BLUE,
        TEAM_GREEN, TEAM_AQUA, TEAM_RED, TEAM_LIGHT_PURPLE, TEAM_YELLOW, TEAM_WHITE
    }
    private static final Render[] RENDERS = Render.values();
    private static final DisplaySlot[] SLOTS = DisplaySlot.values();

    public sealed interface NumberFormat permits Blank, Styled, Fixed {}
    public enum Blank implements NumberFormat { INSTANCE }
    /** A root NBT compound containing a vanilla style, not a text component. */
    public record Styled(NbtCodec.CompoundTag style) implements NumberFormat {
        public Styled { Objects.requireNonNull(style); }
    }
    public record Fixed(NbtCodec.Tag value) implements NumberFormat {
        public Fixed { requireText(value); }
    }

    public record ObjectiveView(NbtCodec.Tag title, Render render, Optional<NumberFormat> format) {
        public ObjectiveView {
            requireText(title);
            Objects.requireNonNull(render);
            Objects.requireNonNull(format);
        }
    }
    public sealed interface ObjectiveAction permits Add, Remove, Update {}
    public record Add(ObjectiveView view) implements ObjectiveAction {
        public Add { Objects.requireNonNull(view); }
    }
    public enum Remove implements ObjectiveAction { INSTANCE }
    public record Update(ObjectiveView view) implements ObjectiveAction {
        public Update { Objects.requireNonNull(view); }
    }
    public record SetObjective(String objective, ObjectiveAction action) implements Packet {
        public SetObjective {
            Objects.requireNonNull(objective);
            Objects.requireNonNull(action);
        }
        @Override public byte[] encode() throws IOException {
            var w = new PacketWriter().varInt(OBJECTIVE).string(objective, MAX_STRING);
            switch (action) {
                case Add a -> writeView(w.u8(0), a.view());
                case Remove ignored -> w.u8(1);
                case Update u -> writeView(w.u8(2), u.view());
            }
            return finish(w);
        }
    }
    /** An empty string on the wire clears the slot; unlike ResetScore, no presence byte. */
    public record SetDisplayObjective(DisplaySlot slot, Optional<String> objective) implements Packet {
        public SetDisplayObjective {
            Objects.requireNonNull(slot);
            Objects.requireNonNull(objective);
            if (objective.isPresent() && objective.get().isEmpty())
                throw new IllegalArgumentException("use Optional.empty() to clear a display slot");
        }
        @Override public byte[] encode() throws IOException {
            return finish(new PacketWriter().varInt(DISPLAY).varInt(slot.ordinal())
                    .string(objective.orElse(""), MAX_STRING));
        }
    }
    public record SetScore(String holder, String objective, int score,
                           Optional<NbtCodec.Tag> display, Optional<NumberFormat> format) implements Packet {
        public SetScore {
            Objects.requireNonNull(holder);
            Objects.requireNonNull(objective);
            Objects.requireNonNull(display).ifPresent(PlayScoreboardPackets::requireText);
            Objects.requireNonNull(format);
        }
        @Override public byte[] encode() throws IOException {
            var w = new PacketWriter().varInt(SCORE).string(holder, MAX_STRING)
                    .string(objective, MAX_STRING).varInt(score).bool(display.isPresent());
            if (display.isPresent()) writeText(w, display.orElseThrow());
            writeFormat(w, format);
            return finish(w);
        }
    }
    /** An absent objective removes all scores for this holder, otherwise just the named score. */
    public record ResetScore(String holder, Optional<String> objective) implements Packet {
        public ResetScore {
            Objects.requireNonNull(holder);
            Objects.requireNonNull(objective);
        }
        @Override public byte[] encode() throws IOException {
            var w = new PacketWriter().varInt(RESET).string(holder, MAX_STRING).bool(objective.isPresent());
            if (objective.isPresent()) w.string(objective.orElseThrow(), MAX_STRING);
            return finish(w);
        }
    }

    public static Packet decode(byte[] bytes) throws IOException {
        var r = reader(bytes);
        int packetId = r.varInt();
        Packet packet;
        if (packetId == OBJECTIVE) {
            String name = r.string(MAX_STRING);
            ObjectiveAction action = switch (r.u8()) {
                case 0 -> new Add(readView(r));
                case 1 -> Remove.INSTANCE;
                case 2 -> new Update(readView(r));
                default -> throw new ProtocolException("unknown scoreboard objective method");
            };
            packet = new SetObjective(name, action);
        } else if (packetId == DISPLAY) {
            DisplaySlot slot = byId(SLOTS, r.varInt(), "scoreboard display slot");
            String name = r.string(MAX_STRING);
            packet = new SetDisplayObjective(slot, name.isEmpty() ? Optional.empty() : Optional.of(name));
        } else if (packetId == SCORE) {
            packet = new SetScore(r.string(MAX_STRING), r.string(MAX_STRING), r.varInt(),
                    r.bool() ? Optional.of(readText(r)) : Optional.empty(), readFormat(r));
        } else if (packetId == RESET) {
            packet = new ResetScore(r.string(MAX_STRING),
                    r.bool() ? Optional.of(r.string(MAX_STRING)) : Optional.empty());
        } else {
            throw new ProtocolException("not a scoreboard objective or score packet: " + packetId);
        }
        r.finish();
        return packet;
    }

    private static ObjectiveView readView(PacketReader r) throws IOException {
        return new ObjectiveView(readText(r), byId(RENDERS, r.varInt(), "scoreboard render type"), readFormat(r));
    }
    private static void writeView(PacketWriter w, ObjectiveView view) throws IOException {
        writeText(w, view.title());
        w.varInt(view.render().ordinal());
        writeFormat(w, view.format());
    }
    private static Optional<NumberFormat> readFormat(PacketReader r) throws IOException {
        if (!r.bool()) return Optional.empty();
        return Optional.of(switch (r.varInt()) {
            case 0 -> Blank.INSTANCE;
            case 1 -> {
                var tag = NbtCodec.readNetwork(r, NbtCodec.DEFAULT_LIMITS);
                if (!(tag instanceof NbtCodec.CompoundTag style))
                    throw new ProtocolException("not a scoreboard number format style");
                yield new Styled(style);
            }
            case 2 -> new Fixed(readText(r));
            default -> throw new ProtocolException("unknown scoreboard number format");
        });
    }
    private static void writeFormat(PacketWriter w, Optional<NumberFormat> format) throws IOException {
        w.bool(format.isPresent());
        if (format.isEmpty()) return;
        switch (format.orElseThrow()) {
            case Blank ignored -> w.varInt(0);
            case Styled style -> w.varInt(1).raw(NbtCodec.writeNetwork(style.style()));
            case Fixed fixed -> writeText(w.varInt(2), fixed.value());
        }
    }

    static NbtCodec.Tag readText(PacketReader r) throws IOException {
        var tag = NbtCodec.readNetwork(r, NbtCodec.DEFAULT_LIMITS);
        if (!isText(tag)) throw new ProtocolException("not a scoreboard text component");
        return tag;
    }
    static void writeText(PacketWriter w, NbtCodec.Tag text) throws IOException {
        w.raw(NbtCodec.writeNetwork(text));
    }
    static void requireText(NbtCodec.Tag tag) {
        if (!isText(tag)) throw new IllegalArgumentException("not a scoreboard text component");
    }
    private static boolean isText(NbtCodec.Tag tag) {
        return tag instanceof NbtCodec.StringTag || tag instanceof NbtCodec.CompoundTag
                || tag instanceof NbtCodec.ListTag;
    }
    static <T> T byId(T[] values, int id, String name) throws ProtocolException {
        if (id < 0 || id >= values.length) throw new ProtocolException("unknown " + name + " " + id);
        return values[id];
    }
}
