package calcite.wire;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayBossEventPackets.*;

public final class PlayBossEventPacketsTest {
    private static final UUID BAR=new UUID(0x0123456789abcdefL,0xfedcba9876543210L);
    private static final NbtCodec.Tag PLAIN=new NbtCodec.StringTag("Portal trial");
    private static final int PACKET=PacketRegistry.id(PLAY,CLIENTBOUND,"boss_event");
    private static NbtCodec.CompoundTag styled(){
        var data=new LinkedHashMap<String,NbtCodec.Tag>();
        data.put("color",new NbtCodec.StringTag("yellow"));data.put("text",new NbtCodec.StringTag("Last gate"));
        data.put("bold",new NbtCodec.ByteTag((byte)1));
        return new NbtCodec.CompoundTag(data);
    }
    static List<byte[]> fixture()throws IOException {
        float nan=Float.intBitsToFloat(0x7fc12345);
        var ops=List.<Operation>of(new Add(PLAIN,0,Color.WHITE,Overlay.PROGRESS,new Flags(0)),new Progress(.35f),
                new Style(Color.PURPLE,Overlay.PROGRESS),new Style(Color.PURPLE,Overlay.NOTCHED_10),
                new Properties(new Flags(1)),new Properties(new Flags(3)),new Properties(new Flags(7)),
                new Name(styled()),new Remove(),new Add(styled(),.6f,Color.PURPLE,Overlay.NOTCHED_10,new Flags(7)),
                new Progress(0),new Progress(nan),new Progress(nan),new Remove());
        var out=new ArrayList<byte[]>(ops.size());
        for(var operation:ops)out.add(write(new Event(BAR,operation)));
        return List.copyOf(out);
    }

    public static void main(String[] args)throws Exception {
        List<byte[]> nativeBodies;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayBossEventPacketsTest.class
                .getResourceAsStream("/wire/boss-events-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=r.lines().map(HexFormat.of()::parseHex).toList();
        }
        var java=fixture();
        check(nativeBodies.size()==14&&java.size()==14,"full native recipient fixture count");
        for(int i=0;i<java.size();i++){
            var bytes=nativeBodies.get(i);
            exact(java.get(i),bytes,"native boss event "+i);
            var decoded=read(bytes);
            eq(decoded.uuid(),BAR);
            exact(write(decoded),bytes,"boss event round trip "+i);
            for(int n=0;n<bytes.length;n++){
                var cut=Arrays.copyOf(bytes,n);
                denied(()->read(cut));
            }
            denied(()->read(Arrays.copyOf(bytes,bytes.length+1)));
        }
        var first=(Add)read(nativeBodies.getFirst()).operation();
        eq(first,new Add(PLAIN,0,Color.WHITE,Overlay.PROGRESS,Flags.of(false,false,false)));
        eq(read(nativeBodies.get(7)).operation(),new Name(styled()));
        var shown=(Add)read(nativeBodies.get(9)).operation();
        check(shown.flags().darkens()&&shown.flags().music()&&shown.flags().fog(),"combined boss property flags");
        check(shown.progress()==.6f&&shown.color()==Color.PURPLE&&shown.overlay()==Overlay.NOTCHED_10,
                "resumed full states after hidden change");
        check(Float.floatToRawIntBits(((Progress)read(nativeBodies.get(11)).operation()).progress())==0x7fc12345,
                "native NaN payload is not canonicalized or clipped by the wire codec");
        var opaque=new Event(BAR,new Properties(new Flags(0x85)));
        eq(read(write(opaque)),opaque);
        check(opaque.operation() instanceof Properties p&&p.flags().darkens()&&!p.flags().music()&&p.flags().fog(),
                "reserved property bit stays distinct from known flags");
        denied(()->read(head(6).toByteArray()));
        denied(()->read(head(-1).toByteArray()));
        for (int kind : new int[]{0,4}) {
            for (int[] v : new int[][]{{-1,0,7},{7,0,7},{0,-1,5},{0,5,5}}) {
                var w = head(kind);
                if (kind == 0) w.raw(NbtCodec.writeNetwork(PLAIN)).f32(.5f);
                w.varInt(v[0]).varInt(v[1]);
                if (kind == 0) w.u8(0);
                int ordinal = v[2] == 7 ? v[0] : v[1];
                PlayScoreboardPacketsTest.denied("Index " + ordinal + " out of bounds for length " + v[2],
                        () -> read(w.toByteArray()));
            }
        }
        denied(()->read(head(3).raw(NbtCodec.writeNetwork(new NbtCodec.IntTag(3))).toByteArray()));
        denied(()->write(new Event(BAR,new Name(new NbtCodec.IntTag(3)))));
        System.out.println("Boss events: 14 exact pinned broadcaster frames, six variants, ordered property changes and binary32 NaN");
    }

    private static PacketWriter head(int kind){return new PacketWriter().varInt(PACKET).uuid(BAR).varInt(kind);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void exact(byte[] a,byte[] b,String label){
        check(Arrays.equals(a,b),label+": "+HexFormat.of().formatHex(a)+" vs "+HexFormat.of().formatHex(b));
    }
    private static void check(boolean yes,String label){if(!yes)throw new AssertionError(label);}
    @FunctionalInterface private interface Run {void go()throws Exception;}
    private static void denied(Run f)throws Exception{
        try{f.go();}catch(IOException e){return;}
        throw new AssertionError("malformed boss event accepted");
    }
}
