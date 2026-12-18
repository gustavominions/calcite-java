package calcite.wire;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import static calcite.wire.PlayBorderPackets.*;

public final class PlayBorderPacketsTest {
    private static final PlayLevelInfoPackets.Border INITIAL =
            new PlayLevelInfoPackets.Border(0,0,512,512,0,29_999_984,5,300);
    static List<Update> fixture() {
        return List.of(new Center(-0.0,19.5),new WarningDelay(128),new WarningDistance(2_000_000),
                new Size(400),new LerpSize(400,80,8),new LerpSize(320,960,4_294_967_313L),new Size(320),
                new Size(64),new LerpSize(64,32,4),new Center(-123.5,.125),new Size(32),
                new Size(Double.longBitsToDouble(0x7ff800000000125aL)),new WarningDelay(-1),
                new WarningDistance(Integer.MIN_VALUE),new LerpSize(1,2,Long.MIN_VALUE));
    }
    public static void main(String[] args) throws Exception {
        var typed = fixture();
        byte[] initialize = PlayLevelInfoPackets.writeBorder(INITIAL);
        if (args.length == 2 && args[0].equals("--emit")) {
            try (var out=new DataOutputStream(Files.newOutputStream(Path.of(args[1])))) {
                emit(out,initialize);
                for (var p:typed) emit(out,p.encode());
            }
            return;
        }
        List<byte[]> nativeBodies;
        try (var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayBorderPacketsTest.class
                .getResourceAsStream("/wire/border-779.hex")),StandardCharsets.US_ASCII))) {
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(typed.size()==15&&nativeBodies.size()==16,"native border body count");
        exact(initialize,nativeBodies.getFirst(),"existing initialize unchanged");
        check(PlayLevelInfoPackets.readBorder(nativeBodies.getFirst()).equals(INITIAL),"existing initial border fields");
        denied(()->decode(initialize));
        for(int i=0;i<typed.size();i++){
            var p=typed.get(i); var data=nativeBodies.get(i+1);
            exact(data,p.encode(),"exact original border update index "+i);
            check(decode(data).equals(p),"typed border update "+i);
            exact(decode(data).encode(),data,"bitwise border round trip "+i);
            denied(()->PlayLevelInfoPackets.readBorder(data));
            for(int k=0;k<data.length;k++){
                var prefix=Arrays.copyOf(data,k);
                denied(()->decode(prefix));
            }
            denied(()->decode(Arrays.copyOf(data,data.length+1)));
        }
        var afterInterruption=(LerpSize)decode(nativeBodies.get(6));
        check(afterInterruption.oldSize()==320&&afterInterruption.targetSize()==960
                &&afterInterruption.remainingTicks()==4_294_967_313L,"interrupted, current diameter and no i32 truncation");
        check(Double.doubleToRawLongBits(((Center)decode(nativeBodies.get(1))).x())==Long.MIN_VALUE,"negative zero center");
        check(Double.doubleToRawLongBits(((Size)decode(nativeBodies.get(12))).diameter())==0x7ff800000000125aL,
                "noncanonical quiet NaN bits in a raw writer fixture");
        denied(()->decode(new PacketWriter().varInt(94).raw(new byte[]{(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,1}).toByteArray()));
        denied(()->decode(new PacketWriter().varInt(92).f64(1).f64(2)
                .raw(new byte[]{(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,(byte)128,1})
                .toByteArray()));
        System.out.println("Border: 15 exact original incremental bodies, unchanged initialize, interrupted lerps, binary64 and signed timing bounds");
    }
    private static void emit(DataOutputStream out,byte[] bytes)throws IOException {
        out.writeInt(bytes.length);out.write(bytes);
    }
    private static void exact(byte[] a,byte[] b,String why) {
        check(Arrays.equals(a,b),why+": "+HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @FunctionalInterface private interface Checked{void run()throws IOException;}
    private static void denied(Checked f)throws IOException{
        try{f.run();}catch(ProtocolException refused){return;}
        throw new AssertionError("invalid border body accepted");
    }
}
