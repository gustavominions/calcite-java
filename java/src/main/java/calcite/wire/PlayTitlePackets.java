package calcite.wire;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 title, subtitle, action bar, clear, and timing. No selection, scheduling or UI state. */
public final class PlayTitlePackets {
    private static final int TITLE = id(CLIENTBOUND, "set_title_text");
    private static final int SUBTITLE = id(CLIENTBOUND, "set_subtitle_text");
    private static final int ACTION_BAR = id(CLIENTBOUND, "set_action_bar_text");
    private static final int CLEAR = id(CLIENTBOUND, "clear_titles");
    private static final int TIMES = id(CLIENTBOUND, "set_titles_animation");

    private PlayTitlePackets() {}

    public sealed interface Packet permits Title, Subtitle, ActionBar, Clear, Times {
        byte[] encode() throws IOException;
    }
    public record Title(NbtCodec.Tag text) implements Packet {
        public Title { checkComponent(text); }
        @Override public byte[] encode() throws IOException { return encodeText(TITLE, text); }
    }
    public record Subtitle(NbtCodec.Tag text) implements Packet {
        public Subtitle { checkComponent(text); }
        @Override public byte[] encode() throws IOException { return encodeText(SUBTITLE, text); }
    }
    public record ActionBar(NbtCodec.Tag text) implements Packet {
        public ActionBar { checkComponent(text); }
        @Override public byte[] encode() throws IOException { return encodeText(ACTION_BAR, text); }
    }
    /** A false reset only clears the current text; a true reset also restores client timing defaults. */
    public record Clear(boolean reset) implements Packet {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(2).varInt(CLEAR).bool(reset));
        }
    }
    /** All three fields are signed, fixed-width ints, not VarInts and not clamped. */
    public record Times(int fadeIn, int stay, int fadeOut) implements Packet {
        @Override public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(13).varInt(TIMES).i32(fadeIn).i32(stay).i32(fadeOut));
        }
    }

    /**
     * Original plugin title ordering: time, optional subtitle, optional title. This pure helper
     * accepts the producer's timing domain; the standalone Times packet remains a signed wire type.
     * A present empty text component is not equivalent to an omitted part.
     */
    public static List<Packet> presentation(Times times, Optional<Subtitle> subtitle, Optional<Title> title) {
        Objects.requireNonNull(times);
        Objects.requireNonNull(subtitle);
        Objects.requireNonNull(title);
        if (times.fadeIn() < 0 || times.stay() < 0 || times.fadeOut() < 0
                || (long)times.fadeIn() + times.stay() + times.fadeOut() > Integer.MAX_VALUE)
            throw new IllegalArgumentException("duration outside cutoff for a title presentation");
        var result = new ArrayList<Packet>(3);
        result.add(times);
        subtitle.ifPresent(result::add);
        title.ifPresent(result::add);
        return List.copyOf(result);
    }

    public static Packet decode(byte[] body) throws IOException {
        var r = reader(body);
        int id = r.varInt();
        Packet p;
        if (id == TITLE) p = new Title(component(r));
        else if (id == SUBTITLE) p = new Subtitle(component(r));
        else if (id == ACTION_BAR) p = new ActionBar(component(r));
        else if (id == CLEAR) p = new Clear(r.bool());
        else if (id == TIMES) p = new Times(r.i32(), r.i32(), r.i32());
        else throw new ProtocolException("not a title packet: " + id);
        r.finish();
        return p;
    }

    private static byte[] encodeText(int id, NbtCodec.Tag c) throws IOException {
        return finish(new PacketWriter().varInt(id).raw(NbtCodec.writeNetwork(c)));
    }
    private static NbtCodec.Tag component(PacketReader r) throws IOException {
        var tag = NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS);
        if (!isComponent(tag)) throw new ProtocolException("not a title text root");
        return tag;
    }
    private static void checkComponent(NbtCodec.Tag tag) {
        if (!isComponent(tag)) throw new IllegalArgumentException("not a title text root");
    }
    private static boolean isComponent(NbtCodec.Tag tag) {
        return tag instanceof NbtCodec.StringTag || tag instanceof NbtCodec.ListTag
                || tag instanceof NbtCodec.CompoundTag;
    }
}
