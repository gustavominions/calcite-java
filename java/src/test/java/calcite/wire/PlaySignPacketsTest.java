package calcite.wire;

import calcite.world.BlockPos;
import java.io.BufferedReader;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import static calcite.wire.PlaySignPackets.*;

public final class PlaySignPacketsTest {
    private static final int OPEN_OR_EDIT=62,BLOCK_UPDATE=9,BLOCK_ENTITY=7;
    private static final BlockPos OAK=new BlockPos(-17,-51,136),HANGING=new BlockPos(300,81,-301),STATUE=new BlockPos(2,72,4);
    private static final List<String> RAW=List.of("§aGuides","Nørth 🧭","","Shore"),BACK=List.of("Rear","South","Entry","");
    record Vector(boolean clientbound,byte[] body) {}

    static List<Vector> fixture()throws IOException{
        var out=new ArrayList<Vector>();
        for(var b:opening(new OpenEditor(OAK,Side.FRONT),6908))out.add(new Vector(true,b));
        out.add(new Vector(false,new Edit(OAK,RAW,Side.FRONT).encode()));
        var first=map("text",text("Guides"),"color",text("gold"));
        var styled=new NbtCodec.ListTag(10,List.of(first,wrap("Nørth 🧭"),wrap(""),wrap("Shore")));
        var front=map("messages",styled,"color",text("blue"),"has_glowing_text",new NbtCodec.ByteTag((byte)1));
        out.add(new Vector(true,new PlayBlockEntityDataPacket(OAK,7,
                map("front_text",front,"back_text",empty(),"is_waxed",new NbtCodec.ByteTag((byte)0))).encode()));

        for(var b:opening(new OpenEditor(HANGING,Side.BACK),7552))out.add(new Vector(true,b));
        out.add(new Vector(false,new Edit(HANGING,BACK,Side.BACK).encode()));
        var filtered=map("messages",lines(BACK),"filtered_messages",lines(List.of("Rear","","Entry","")));
        out.add(new Vector(true,new PlayBlockEntityDataPacket(HANGING,8,
                map("front_text",empty(),"back_text",filtered,"is_waxed",new NbtCodec.ByteTag((byte)0))).encode()));
        out.add(new Vector(true,new PlayBlockEntityDataPacket(STATUE,47,new NbtCodec.CompoundTag(Map.of())).encode()));
        out.add(new Vector(false,new Edit(OAK,List.of("x".repeat(382)+"🧭","123","","four"),Side.BACK).encode()));
        return List.copyOf(out);
    }

    public static void main(String[] args)throws Exception{
        var vectors=fixture();
        if(args.length==2&&args[0].equals("--emit")){
            try(var out=new DataOutputStream(Files.newOutputStream(Path.of(args[1])))){
                for(var v:vectors){out.writeBoolean(v.clientbound());out.writeInt(v.body().length);out.write(v.body());}
            }
            return;
        }
        List<byte[]> nativeBodies;
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlaySignPacketsTest.class
                .getResourceAsStream("/wire/sign-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=reader.lines().map(HexFormat.of()::parseHex).toList();
        }
        check(nativeBodies.size()==10&&vectors.size()==10,"pinned native fixture count");
        for(int i=0;i<vectors.size();i++){
            var v=vectors.get(i);var data=nativeBodies.get(i);
            exact(data,v.body(),"native editor/update body "+i);
            exact(data,decode(v.clientbound(),data),"exact Java roundtrip "+i);
            for(int k=0;k<data.length;k++){
                var prefix=Arrays.copyOf(data,k);
                denied(()->decode(v.clientbound(),prefix));
            }
            denied(()->decode(v.clientbound(),Arrays.copyOf(data,data.length+1)));
        }
        check(decodeOpen(nativeBodies.get(1)).equals(new OpenEditor(OAK,Side.FRONT))
                && decodeOpen(nativeBodies.get(5)).equals(new OpenEditor(HANGING,Side.BACK)), "both editor sides");
        check(decodeEdit(nativeBodies.get(2)).lines().getFirst().equals("§aGuides")
                && decodeEdit(nativeBodies.getLast()).lines().getFirst().length()==384,"raw submit and UTF-16 limit");
        var oak=PlayBlockEntityDataPacket.decode(nativeBodies.get(3)).updateTag().children();
        check(oak.keySet().equals(java.util.Set.of("front_text","back_text","is_waxed")),"disk-only metadata absent");
        var oakFront=(NbtCodec.CompoundTag)oak.get("front_text");
        var msg=(NbtCodec.ListTag)oakFront.children().get("messages");
        check(msg.elements().getFirst().equals(map("text",text("Guides"),"color",text("gold")))
                && !oakFront.children().containsKey("filtered_messages"),"native strip/style outcome and redundant filter omitted");
        var hanging=PlayBlockEntityDataPacket.decode(nativeBodies.get(7)).updateTag().children();
        check(((NbtCodec.CompoundTag)hanging.get("back_text")).children().get("filtered_messages")
                .equals(lines(List.of("Rear","","Entry",""))),"separate filtered rear line view");
        check(PlayBlockEntityDataPacket.decode(nativeBodies.get(8)).updateTag().children().isEmpty(),"empty update is compound");
        denied(()->decodeOpen(nativeBodies.get(2)));
        denied(()->decodeEdit(nativeBodies.get(1)));
        denied(()->decodeOpen(new PacketWriter().varInt(OPEN_OR_EDIT).i64(OAK.pack()).varInt(2).toByteArray()));
        denied(()->decodeEdit(new PacketWriter().varInt(OPEN_OR_EDIT).i64(OAK.pack()).string("x".repeat(383)+"🧭",385)
                .string("",384).string("",384).string("",384).varInt(0).toByteArray()));
        denied(()->PlayBlockEntityDataPacket.decode(new PacketWriter().varInt(BLOCK_ENTITY).i64(OAK.pack()).varInt(-1).u8(10).u8(0).toByteArray()));
        denied(()->PlayBlockEntityDataPacket.decode(new PacketWriter().varInt(BLOCK_ENTITY).i64(OAK.pack()).varInt(7).u8(0).toByteArray()));
        System.out.println("Sign: 10 exact native editor/state/edit/data bodies, both signs/sides, compound update tags and 384 UTF-16 boundary");
    }
    private static byte[] decode(boolean clientbound,byte[] body)throws IOException{
        if(!clientbound)return decodeEdit(body).encode();
        if(body.length>0&&body[0]==BLOCK_UPDATE)return PlayBlockActionPackets.writeResponse(PlayBlockActionPackets.readResponse(body));
        if(body.length>0&&body[0]==BLOCK_ENTITY)return PlayBlockEntityDataPacket.decode(body).encode();
        return decodeOpen(body).encode();
    }
    private static NbtCodec.CompoundTag map(Object... args){
        var data=new HashMap<String,NbtCodec.Tag>();
        for(int i=0;i<args.length;i+=2)data.put((String)args[i],(NbtCodec.Tag)args[i+1]);
        return new NbtCodec.CompoundTag(data);
    }
    private static NbtCodec.StringTag text(String s){return new NbtCodec.StringTag(s);}
    private static NbtCodec.CompoundTag wrap(String s){return map("",text(s));}
    private static NbtCodec.ListTag lines(List<String> s){return new NbtCodec.ListTag(8,s.stream().map(x->(NbtCodec.Tag)text(x)).toList());}
    private static NbtCodec.CompoundTag empty(){return map("messages",lines(List.of("","","","")));}
    private static void exact(byte[] a,byte[] b,String why){
        if(!Arrays.equals(a,b))throw new AssertionError(why+": "+HexFormat.of().formatHex(a)+" != "+HexFormat.of().formatHex(b));
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    @FunctionalInterface private interface Checked{void run()throws IOException;}
    private static void denied(Checked f)throws IOException{
        try{f.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("malformed sign packet accepted");
    }
}
