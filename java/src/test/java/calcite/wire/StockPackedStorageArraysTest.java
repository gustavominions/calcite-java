package calcite.wire;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Function;
import java.util.zip.GZIPInputStream;

/** Actual native D258 primitive output spans, signed data, all byte alignments. */
public final class StockPackedStorageArraysTest {
    static final Function<Tag,PalettePayload> MISS=ignored->null;
    record Row(int kind,int count,int offset,byte[] expected,Named named){}
    static void require(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static List<Row> witness()throws Exception {
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockPackedStorageArraysTest.class.getResourceAsStream("stock-packed-storage-arrays-native.bin.gz")))){raw=in.readAllBytes();}
        require(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals("3ce4cf9aa1afefb1eb99decfee08882817e3f8c42292d6f77f5afff57b5572ab"),"actual native array witness identity");
        var in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);int rows=in.getInt();var data=new ArrayList<Row>();
        for(int i=0;i<rows;i++){
            int kind=in.getInt(),n=in.getInt(),alignment=in.getInt();
            byte[] b=new byte[in.getInt()];in.get(b);
            data.add(new Row(kind,n,(11+alignment)&7,b,NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS)));
        }
        require(!in.hasRemaining()&&rows==528,"all native array witness rows");
        return List.copyOf(data);
    }
    private static void values(Row row){
        var fields=(CompoundTag)row.named.tag();var name=fields.children().keySet().iterator().next();
        require((10+name.length()&7)==row.offset&&fields.children().size()==1,"all native output positions");
        Tag array=fields.children().get(name);require(array.type()==row.kind,"native array kind");
        if(array instanceof IntArrayTag ints){
            require(ints.length()==row.count,"native int length");
            int v=0x98765432;
            for(int i=0;i<ints.length();i++){
                v=v*1664525+1013904223;
                int want=switch(i%13){case 0->Integer.MIN_VALUE;case 1->Integer.MAX_VALUE;case 2->-1;case 3->0;default->v;};
                require(ints.get(i)==want,"native int value");
            }
        }else if(array instanceof LongArrayTag longs){
            require(longs.length()==row.count,"native long length");
            long v=0x0123456789abcdefL;
            for(int i=0;i<longs.length();i++){
                v=v*6364136223846793005L+1442695040888963407L;
                long want=switch(i%13){case 0->Long.MIN_VALUE;case 1->Long.MAX_VALUE;case 2->-1;case 3->0;default->v;};
                require(longs.get(i)==want,"native long value");
            }
        }else {
            var bytes=(ByteArrayTag)array;require(bytes.length()==row.count,"native byte length");
            for(int i=0;i<bytes.length();i++)require(bytes.get(i)==(byte)(i*37+5),"native byte value");
        }
    }
    private static void depthAndOwnership()throws Exception{
        int[] input={1,-2,3,Integer.MIN_VALUE};Tag array=new IntArrayTag(input);
        input[0]=999;int[] copy=((IntArrayTag)array).value();copy[1]=555;
        var root=new Named("owned",new CompoundTag(Map.of("nested",array)));
        require(Arrays.equals(NbtCodec.writeNamedWithPaletteCache(root,MISS),NbtCodec.writeNamed(root)),"source and returned arrays cannot be changed");
        require(((IntArrayTag)array).get(0)==1&&((IntArrayTag)array).get(1)==-2,"public copy ownership unchanged");
        var tag=array;
        for(int i=0;i<65;i++)tag=new CompoundTag(Map.of("nested",tag));
        var deep=new Named("",tag);
        boolean a=false,b=false;try{NbtCodec.writeNamedWithPaletteCache(deep,MISS);}catch(IOException e){a=true;}
        try{NbtCodec.writeNamedWithPaletteCacheScalar(deep,MISS);}catch(IOException e){b=true;}
        require(a&&b,"both cached paths retain depth refusals");
    }
    public static void main(String[] args)throws Exception{
        long bytes=0,primitive=0;int[] align=new int[3];
        for(var row:witness()){
            values(row);var named=row.named;
            byte[] candidate=NbtCodec.writeNamedWithPaletteCache(named,MISS);
            require(Arrays.equals(candidate,row.expected)&&Arrays.equals(NbtCodec.writeNamedWithPaletteCacheScalar(named,MISS),row.expected)
                    &&Arrays.equals(NbtCodec.writeNamed(named),row.expected),"native scalar and cached packed bytes");
            byte[] packet=NbtCodec.writeNetwork(named.tag());
            require(packet.length+2==row.expected.length&&packet[0]==row.expected[0]&&
                    Arrays.equals(packet,1,packet.length,row.expected,3,row.expected.length),"network writer unchanged");
            bytes+=candidate.length;primitive+=row.count;
            align[row.kind==11?0:row.kind==12?1:2]|=1<<row.offset;
        }
        depthAndOwnership();require(Arrays.equals(align,new int[]{255,255,255}),"all 8 byte offsets of each array kind");
        System.out.printf("528 native named NBT rows, %d signed primitive cells, %d identical raw bytes, all 8 input offsets; scalar, network, depth and ownership preserved%n",primitive,bytes);
    }
}
