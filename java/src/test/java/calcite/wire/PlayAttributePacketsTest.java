package calcite.wire;

import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;
import static calcite.wire.PlayAttributePackets.*;
import static calcite.wire.PlayAttributePackets.Operation.*;

public final class PlayAttributePacketsTest {
    private static final Modifier TIDE=new Modifier("fixture:tide",.0625,ADD_MULTIPLIED_BASE);
    private static final Modifier CHARM=new Modifier("fixture:charm",4,ADD_VALUE);
    private static final Update SCALAR=new Update(5,List.of(new Attribute(5,12.5,
            List.of(new Modifier("fixture:bonus",-.125,ADD_MULTIPLIED_TOTAL))),new Attribute(9,3,List.of())));
    private static final int ID=PacketRegistry.id(PLAY,CLIENTBOUND,"update_attributes");

    private static List<byte[]> fixture()throws ProtocolException {
        int speed=pinnedId("movement_speed").orElseThrow(), health=pinnedId("max_health").orElseThrow();
        int gravity=pinnedId("gravity").orElseThrow();
        return List.of(
                write(new Update(217,List.of(new Attribute(speed,.125,List.of(
                        new Modifier("fixture:boots",-.25,ADD_MULTIPLIED_TOTAL),
                        new Modifier("minecraft:sprint",.03125,ADD_VALUE),TIDE)),
                        new Attribute(health,28,List.of(CHARM)),new Attribute(gravity,-0.0,List.of())))),
                write(new Update(217,List.of(new Attribute(health,24,List.of(CHARM)),new Attribute(speed,.125,List.of(
                        TIDE,new Modifier("fixture:boots",-.125,ADD_MULTIPLIED_TOTAL)))))),
                write(new Update(217,List.of(new Attribute(speed,.125,List.of())))),
                write(new Update(300,List.of())),
                write(SCALAR),
                write(remap(SCALAR,id->id==5?9:id==9?5:id)),
                write(remap(SCALAR,id->id==5?200:id==200?5:id)));
    }

    public static void main(String[] args)throws Exception {
        var java=fixture();
        if(args.length==2&&args[0].equals("--emit")){
            try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[1])))){
                for(var p:java){out.writeInt(p.length);out.write(p);}
            }
            return;
        }
        List<byte[]> nativeBodies;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayAttributePacketsTest.class
                .getResourceAsStream("/wire/update-attributes-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=r.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(java.size()==7&&nativeBodies.size()==java.size(),"native packet count");
        for(int i=0;i<java.size();i++){
            var body=nativeBodies.get(i);
            bytes(java.get(i),body,"native attributes body "+i);
            bytes(write(read(body)),body,"native read/write "+i);
            for(int len=0;len<body.length;len++){
                var cut=Arrays.copyOf(body,len);
                denied(()->read(cut));
            }
            denied(()->read(Arrays.copyOf(body,body.length+1)));
        }
        var full=read(java.getFirst());
        eq(full.attributes().stream().map(Attribute::networkId).toList(),List.of(26,23,18));
        check(Double.doubleToRawLongBits(full.attributes().getLast().base())==Long.MIN_VALUE,"raw binary64 -0 base");
        eq(full.attributes().getFirst().modifiers().stream().map(Modifier::id).toList(),List.of("fixture:boots","minecraft:sprint","fixture:tide"));
        var dirty=read(java.get(1));
        eq(dirty.attributes().stream().map(Attribute::networkId).toList(),List.of(23,26));
        eq(dirty.attributes().getLast().modifiers().stream().map(Modifier::id).toList(),List.of("fixture:tide","fixture:boots"));
        check(read(java.get(2)).attributes().getFirst().modifiers().isEmpty(),"removing all modifiers still sends base");
        var swapped=read(java.get(5));var custom=read(java.get(6));
        eq(swapped.attributes().stream().map(Attribute::networkId).toList(),List.of(9,5));
        eq(custom.attributes().stream().map(Attribute::networkId).toList(),List.of(200,9));
        eq(swapped.attributes().getFirst().modifiers(),SCALAR.attributes().getFirst().modifiers());
        eq(custom.entity(),SCALAR.entity());
        eq(pinnedId("max_health"),pinnedId("minecraft:max_health"));
        check(pinnedName(200).isEmpty()&&pinnedId("fixture:custom").isEmpty(),"custom projection doesn't invent built-in name");
        denied(()->remap(SCALAR,id->5));
        denied(()->remap(SCALAR,id->-1));
        denied(()->write(new Update(8,List.of(new Attribute(4,1,List.of()),new Attribute(4,2,List.of())))));
        denied(()->write(new Update(8,List.of(new Attribute(7,1,List.of(new Modifier("bonus",1,ADD_VALUE),
                new Modifier("minecraft:bonus",2,ADD_MULTIPLIED_BASE)))))));
        denied(()->read(new PacketWriter().varInt(ID).varInt(8).varInt(Integer.MAX_VALUE).toByteArray()));
        denied(()->read(new PacketWriter().varInt(ID).varInt(8).varInt(1).varInt(1).f64(20).varInt(Integer.MAX_VALUE).toByteArray()));
        denied(()->read(badModifierOperation(3)));
        denied(()->read(badModifierOperation(-1)));
        var rawNaN=new PacketWriter().varInt(ID).varInt(8).varInt(1).varInt(1).i64(0x7ff8123456789abcl).varInt(0).toByteArray();
        bytes(write(read(rawNaN)),rawNaN,"wire values are raw binary64, not gameplay normalization");
        System.out.println("Attribute wire: 7 exact pinned snapshots/remaps, preserved order and binary64, malformed packets rejected");
    }

    private static byte[] badModifierOperation(int op){
        return new PacketWriter().varInt(ID).varInt(8).varInt(1).varInt(1).f64(20).varInt(1)
                .string("fixture:bad",32767).f64(0).varInt(op).toByteArray();
    }
    private static void bytes(byte[] a,byte[] b,String why){
        check(Arrays.equals(a,b),why+": "+HexFormat.of().formatHex(a)+" vs "+HexFormat.of().formatHex(b));
    }
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
    private static void check(boolean yes,String reason){if(!yes)throw new AssertionError(reason);}
    @FunctionalInterface private interface Try { void run()throws Exception; }
    private static void denied(Try f)throws Exception{
        try{f.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("invalid attribute wire data accepted");
    }
}
