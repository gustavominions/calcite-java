package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.security.MessageDigest;
import java.util.*;

public final class NamedChunkNbtBench {
    private static volatile Object[] sink;

    public static void main(String[] args) throws Exception {
        var mode=args.length>0?args[0]:"roundtrip";
        var shape=args.length>1?args[1]:"mixed";
        var tags=new ArrayList<Tag>();
        for(int sy=-4;sy<20;sy++){
            var fields=new LinkedHashMap<String,Tag>();
            int entries=shape.equals("mixed")?32:1;
            var blocks=new ArrayList<Tag>();
            for(int i=0;i<entries;i++){
                var state=new LinkedHashMap<String,Tag>();
                state.put("Name",new StringTag("minecraft:block_"+i));
                state.put("Properties",new CompoundTag(Map.of("state",new StringTag(i%3==0?"constant":"alternative"))));
                blocks.add(new CompoundTag(state));
            }
            var palette=new LinkedHashMap<String,Tag>();
            palette.put("palette",new ListTag(10,blocks));
            if(entries>1){
                long[] ids=new long[342];
                for(int i=0;i<ids.length;i++)ids[i]=0x0123456789abL*i;
                palette.put("data",new LongArrayTag(ids));
            }
            fields.put("block_states",new CompoundTag(palette));
            fields.put("biomes",new CompoundTag(Map.of("palette",new ListTag(8,List.of(new StringTag("minecraft:plains"))))));
            fields.put("SkyLight",new ByteArrayTag(new byte[2048]));
            fields.put("BlockLight",new ByteArrayTag(new byte[2048]));
            fields.put("Y",new ByteTag((byte)sy));
            tags.add(new CompoundTag(fields));
        }
        var root=new LinkedHashMap<String,Tag>();
        root.put("xPos",new IntTag(42));
        root.put("zPos",new IntTag(-3));
        root.put("sections",new ListTag(10,tags));
        var named=new Named("",new CompoundTag(root));
        byte[] wire=NbtCodec.writeNamed(named);
        var digest=MessageDigest.getInstance("SHA-256");
        for(int round=0;round<14;round++){
            var rows=new Object[96];
            long start=System.nanoTime();
            for(int i=0;i<rows.length;i++){
                rows[i]=switch(mode){
                    case "decode" -> NbtCodec.readNamed(wire,NbtCodec.DEFAULT_LIMITS);
                    case "encode" -> NbtCodec.writeNamed(named);
                    case "roundtrip" -> NbtCodec.writeNamed(NbtCodec.readNamed(wire,NbtCodec.DEFAULT_LIMITS));
                    default -> throw new IllegalArgumentException("unknown mode " + mode);
                };
            }
            long elapsed=System.nanoTime()-start;
            sink=rows;
            var sample=rows[round];
            var encoded=sample instanceof Named n?NbtCodec.writeNamed(n):(byte[])sample;
            if(!Arrays.equals(wire,encoded))throw new AssertionError("named NBT bytes changed");
            digest.update(encoded);
            if(round>=6)System.out.println(elapsed/(rows.length*1000d));
        }
        System.out.println(HexFormat.of().formatHex(digest.digest()));
    }
}
