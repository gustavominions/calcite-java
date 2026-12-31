package calcite.world;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;
import static calcite.world.RuntimePalette.Kind.BLOCK_STATES;

/** Real native compact generated storage, promotions, raw/packet/disk and physical cold. */
public final class StockGeneratedSub4Test {
    private static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    private static final ChunkSectionNbt.Registry BLOCKS=GeneratedBlockRegistry.stock().names();
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    public record Frame(int storageBits,byte[] wire,byte[] aligned,RuntimePalette.DiskData disk,int[] values){}
    public record Input(int count,int style,Frame frame){}
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    static ByteBuffer nativeRows()throws Exception{
        byte[] raw;
        try(var in=new GZIPInputStream(Objects.requireNonNull(StockGeneratedSub4Test.class.getResourceAsStream("stock-generated-sub4-native.bin.gz")))){raw=in.readAllBytes();}
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals("b81541906c426ba918580987200670e1449049dce6abb4c15216a6af96a2937e"),"pinned native BlockContainer source bytes");
        return ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
    }
    private static byte[] bytes(ByteBuffer in){var v=new byte[in.getInt()];in.get(v);return v;}
    static Frame frame(ByteBuffer in){
        int bits=in.getInt();byte[] wire=bytes(in),aligned=bytes(in);
        int[] keys=new int[in.getInt()];for(int i=0;i<keys.length;i++)keys[i]=in.getInt();
        long[] data=new long[in.getInt()];for(int i=0;i<data.length;i++)data[i]=in.getLong();
        int[] cells=new int[4096];for(int i=0;i<cells.length;i++)cells[i]=in.getInt();
        return new Frame(bits,wire,aligned,new RuntimePalette.DiskData(keys,data.length==0?null:data),cells);
    }
    static List<Input> inputs()throws Exception{
        var in=nativeRows();int n=in.getInt();var samples=new ArrayList<Input>();
        for(int c=0;c<n;c++){
            int count=in.getInt(),style=in.getInt();var initial=frame(in);samples.add(new Input(count,style,initial));frame(in);
            int steps=in.getInt();for(int i=0;i<steps;i++){in.getInt();in.getInt();in.getInt();frame(in);}
        }
        check(!in.hasRemaining(),"native witness complete");return List.copyOf(samples);
    }
    static void same(RuntimePalette actual,Frame expected,boolean compact){
        check(actual.bits()==Math.max(4,expected.storageBits()),"ordinary wire width");
        check(actual.storageBits()==(compact?expected.storageBits():Math.max(4,expected.storageBits())),"actual internal width");
        check(Arrays.equals(actual.wire(),expected.wire())&&Arrays.equals(actual.wireAligned(),expected.aligned()),"native wire slot order/bytes");
        var disk=actual.pack();check(Arrays.equals(disk.palette(),expected.disk().palette())&&Arrays.equals(disk.data(),expected.disk().data()),"native disk exact words/first-cell palette");
        for(int i=0;i<4096;i++)if(actual.get(i)!=expected.values()[i])throw new AssertionError("native value at "+i);
    }
    private static ChunkNbtDocument body(ChunkPos at,RuntimePalette first,RuntimePalette last){
        return ChunkNbtDocument.createFull(at,0).withSection(ChunkSectionNbt.create(0).withPalette(BLOCK_STATES,BLOCKS,first))
                .withSection(ChunkSectionNbt.create(1).withPalette(BLOCK_STATES,BLOCKS,last));
    }
    static RuntimePalette create(Frame f,boolean compact){var disk=f.disk();return RuntimePalette.generatedBlocks(PROPS.stateCount(),disk.palette(),disk.palette().length,4,disk.data(),compact);}
    public static void main(String[] args)throws Exception{
        var in=nativeRows();int count=in.getInt();check(count==28,"all seven native widths x four patterns");
        int snapshots=0,steps=0,mem=0,baseMem=0,cold=0;var packer=new StockGeneratedSections();
        var temp=Files.createTempDirectory("generated-sub4-native");
        try{
            for(int c=0;c<count;c++){
                int kinds=in.getInt(),style=in.getInt();Frame initial=frame(in),copyExpected=frame(in);snapshots+=2;
                var baseline=packer.pack(initial.values(),0).palette();
                check(baseline.storageBits()==4,"default generated owner remains scalar");
                var generated=baseline.pack();
                var actual=RuntimePalette.generatedBlocks(PROPS.stateCount(),generated.palette(),generated.palette().length,4,generated.data(),true);
                check(actual.storageBits()==(kinds<=2?1:kinds<=4?2:3),"controlled native generated storage bits "+kinds+"/"+style);
                mem+=actual.storageWords()*8;baseMem+=baseline.storageWords()*8;
                same(actual,initial,true);same(baseline,initial,false);
                check(actual.sameExact(baseline)&&baseline.sameExact(actual),"exact same wire/slots between packed representations");
                var loaded=RuntimePalette.unpack(BLOCK_STATES,PROPS.stateCount(),initial.disk());
                check(loaded.storageBits()==4&&actual.sameExact(loaded),"cold reader remains old width and same exact slots");
                var copy=actual.copyExact();same(copy,copyExpected,true);check(copy.sameExact(actual),"compact independent copy");
                int operations=in.getInt();Frame last=initial;
                for(int i=0;i<operations;i++){
                    int at=in.getInt(),state=in.getInt(),before=in.getInt();last=frame(in);snapshots++;steps++;
                    check(!R.hasBlockEntity(state),"stock ordinary inert fixture key");
                    check(actual.getAndSet(at,state)==before&&baseline.getAndSet(at,state)==before,"native old state/promotion");
                    same(actual,last,true);same(baseline,last,false);check(actual.sameExact(baseline),"wire and palette stable on promotion");
                }
                same(copy,initial,true); // source mutation did not change compact copy
                var pos=new ChunkPos(-32+c,64);var doc=body(pos,copy,actual);byte[] raw=doc.bytes();
                try(var region=AnvilRegionFile.open(temp,pos.regionX(),pos.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,1);}
                try(var region=AnvilRegionFile.openReadOnly(temp,pos.regionX(),pos.regionZ())){
                    var read=ChunkNbtDocument.read(region.read(pos).orElseThrow());check(Arrays.equals(raw,read.bytes()),"native raw physical cold document");
                    for(int section=0;section<2;section++){
                        var expected=section==0?initial:last;
                        var re=read.section(section).orElseThrow().palette(BLOCK_STATES,BLOCKS).orElseThrow();
                        var d=re.pack();check(Arrays.equals(d.palette(),expected.disk().palette())&&Arrays.equals(d.data(),expected.disk().data()),"cold native exact canonical disk body");
                        for(int i=0;i<4096;i++)check(re.get(i)==expected.values()[i],"cold native content");
                        cold++;
                    }
                }
            }
            check(!in.hasRemaining()&&cold==56&&mem==35328&&baseMem==57344,"native complete low-entropy memory and cold proof");
            var wide=new BitStorage(7,4096);wide.set(3,1);
            check(RuntimePalette.generatedBlocks(PROPS.stateCount(),new int[]{1,10},2,7,wide.words(),true).storageBits()==7,"nonminimal width remains old path");
            var malformed=new long[256];malformed[0]=7; // old invalid direct API may not truncate to a valid sub-four index
            check(RuntimePalette.generatedBlocks(PROPS.stateCount(),new int[]{1,10},2,4,malformed,true).storageBits()==4,"non-fitting nibble never narrowed");
            malformed[0]=3;
            check(RuntimePalette.generatedBlocks(PROPS.stateCount(),new int[]{1,10,15},3,4,malformed,true).storageBits()==4,"unused representable slot never accepted");
            System.out.printf("native generated sub4: %d cases, %d complete snapshots, %d mutation/promotion steps, %d physical cold sections, retained storage %d -> %d bytes (%.2f%% less), exact packet/disk/cells%n",count,snapshots,steps,cold,baseMem,mem,100.0*(baseMem-mem)/baseMem);
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
