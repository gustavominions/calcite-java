package calcite.wire;

import calcite.world.BlockPos;
import java.util.List;
import java.util.Objects;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PacketRegistry.Direction.SERVERBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Protocol 779 sign editor presentation and client submission. An edit is never applied here. */
public final class PlaySignPackets {
    private static final int OPEN = id(CLIENTBOUND,"open_sign_editor");
    private static final int EDIT = id(SERVERBOUND,"sign_update");
    public static final int MAX_LINE_UNITS = 384;

    private PlaySignPackets() {}

    public enum Side { BACK, FRONT }
    public record OpenEditor(BlockPos pos, Side side) {
        public OpenEditor { Objects.requireNonNull(pos);Objects.requireNonNull(side); }
        public byte[] encode() throws ProtocolException {
            return finish(new PacketWriter(10).varInt(OPEN).i64(pos.pack()).varInt(side.ordinal()));
        }
    }
    /** The 26.4.1 layout is position, exactly four strings, then the side VarInt. */
    public record Edit(BlockPos pos, List<String> lines, Side side) {
        public Edit {
            Objects.requireNonNull(pos);Objects.requireNonNull(side);
            lines=List.copyOf(lines);
            if(lines.size()!=4)throw new IllegalArgumentException("a sign update has exactly four lines");
            if(lines.stream().anyMatch(s->s.length()>MAX_LINE_UNITS))
                throw new IllegalArgumentException("sign line exceeds 384 UTF-16 units");
        }
        public byte[] encode() throws ProtocolException {
            var w=new PacketWriter().varInt(EDIT).i64(pos.pack());
            for(var line:lines)w.string(line,MAX_LINE_UNITS);
            return finish(w.varInt(side.ordinal()));
        }
    }
    /** The original sends the visible sign block state before asking that client to open its editor. */
    public static List<byte[]> opening(OpenEditor opening,int state) throws ProtocolException {
        if(state<0)throw new IllegalArgumentException("negative sign block state ID");
        return List.of(PlayBlockActionPackets.writeResponse(new PlayBlockActionPackets.Update(opening.pos().pack(),state)),
                opening.encode());
    }
    public static OpenEditor decodeOpen(byte[] body) throws ProtocolException {
        var r=expect(body,OPEN);
        var out=new OpenEditor(BlockPos.unpack(r.i64()),side(r.varInt()));
        r.finish();return out;
    }
    public static Edit decodeEdit(byte[] body) throws ProtocolException {
        var r=expect(body,EDIT);
        var pos=BlockPos.unpack(r.i64());
        var lines=List.of(r.string(MAX_LINE_UNITS),r.string(MAX_LINE_UNITS),r.string(MAX_LINE_UNITS),r.string(MAX_LINE_UNITS));
        var out=new Edit(pos,lines,side(r.varInt()));
        r.finish();return out;
    }
    private static Side side(int id)throws ProtocolException{
        return switch(id){
            case 0->Side.BACK;
            case 1->Side.FRONT;
            default->throw new ProtocolException("unknown sign text side "+id);
        };
    }
}
