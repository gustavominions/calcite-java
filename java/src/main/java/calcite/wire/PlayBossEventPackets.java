package calcite.wire;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayPacketSupport.*;

/** Pinned clientbound boss-event operations; caller owns bar state and eligible recipients. */
public final class PlayBossEventPackets {
    private static final int ID=id(CLIENTBOUND,"boss_event");
    private PlayBossEventPackets() {}

    public enum Color { PINK, BLUE, RED, GREEN, YELLOW, PURPLE, WHITE }
    public enum Overlay { PROGRESS, NOTCHED_6, NOTCHED_10, NOTCHED_12, NOTCHED_20 }
    private static final Color[] COLORS=Color.values();
    private static final Overlay[] OVERLAYS=Overlay.values();

    /** Opaque raw unsigned flag byte; only the three low bits have defined meaning. */
    public record Flags(int bits) {
        public Flags {
            if(bits<0||bits>255)throw new IllegalArgumentException("boss bar properties outside unsigned byte");
        }
        public static Flags of(boolean darkens,boolean music,boolean fog){
            return new Flags((darkens?1:0)|(music?2:0)|(fog?4:0));
        }
        public boolean darkens(){return (bits&1)!=0;}
        public boolean music(){return (bits&2)!=0;}
        public boolean fog(){return (bits&4)!=0;}
    }

    public sealed interface Operation permits Add,Remove,Progress,Name,Style,Properties {}
    public record Add(NbtCodec.Tag name,float progress,Color color,Overlay overlay,Flags flags) implements Operation {
        public Add { Objects.requireNonNull(name);Objects.requireNonNull(color);Objects.requireNonNull(overlay);Objects.requireNonNull(flags); }
    }
    public record Remove() implements Operation {}
    public record Progress(float progress) implements Operation {}
    public record Name(NbtCodec.Tag name) implements Operation { public Name { Objects.requireNonNull(name); } }
    public record Style(Color color,Overlay overlay) implements Operation {
        public Style { Objects.requireNonNull(color);Objects.requireNonNull(overlay); }
    }
    public record Properties(Flags flags) implements Operation { public Properties { Objects.requireNonNull(flags); } }
    public record Event(UUID uuid,Operation operation) {
        public Event { Objects.requireNonNull(uuid);Objects.requireNonNull(operation); }
        public static Event remove(UUID uuid){return new Event(uuid,new Remove());}
    }

    public static byte[] write(Event event)throws IOException {
        var w=new PacketWriter(48).varInt(ID).uuid(event.uuid());
        switch(event.operation()){
            case Add a -> {
                w.varInt(0);name(w,a.name());
                w.f32(a.progress()).varInt(a.color().ordinal()).varInt(a.overlay().ordinal()).u8(a.flags().bits());
            }
            case Remove ignored -> w.varInt(1);
            case Progress p -> w.varInt(2).f32(p.progress());
            case Name n -> { w.varInt(3);name(w,n.name()); }
            case Style s -> w.varInt(4).varInt(s.color().ordinal()).varInt(s.overlay().ordinal());
            case Properties p -> w.varInt(5).u8(p.flags().bits());
        }
        return finish(w);
    }

    public static Event read(byte[] body)throws IOException {
        var r=expect(body,ID);
        UUID uuid=r.uuid();
        int kind=r.varInt();
        Operation operation=switch(kind){
            case 0 -> new Add(name(r),r.f32(),color(r.varInt()),overlay(r.varInt()),new Flags(r.u8()));
            case 1 -> new Remove();
            case 2 -> new Progress(r.f32());
            case 3 -> new Name(name(r));
            case 4 -> new Style(color(r.varInt()),overlay(r.varInt()));
            case 5 -> new Properties(new Flags(r.u8()));
            default -> throw new ProtocolException("Index "+kind+" out of bounds for length 6");
        };
        r.finish();return new Event(uuid,operation);
    }

    private static Color color(int id)throws ProtocolException {
        if(id<0||id>=COLORS.length)throw new ProtocolException("invalid boss bar color "+id);
        return COLORS[id];
    }
    private static Overlay overlay(int id)throws ProtocolException {
        if(id<0||id>=OVERLAYS.length)throw new ProtocolException("invalid boss bar overlay "+id);
        return OVERLAYS[id];
    }
    private static NbtCodec.Tag checkedName(NbtCodec.Tag tag)throws ProtocolException{
        if(tag.type()!=8&&tag.type()!=9&&tag.type()!=10)
            throw new ProtocolException("boss bar name needs a text component NBT root");
        return tag;
    }
    private static void name(PacketWriter w,NbtCodec.Tag tag)throws IOException{
        w.raw(NbtCodec.writeNetwork(checkedName(tag)));
    }
    private static NbtCodec.Tag name(PacketReader r)throws IOException{
        return checkedName(NbtCodec.readNetwork(r,NbtCodec.DEFAULT_LIMITS));
    }
}
