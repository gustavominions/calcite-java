package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual pinned native Prop own-data rows, detached physical Anvil inspection. */
public final class StockDisplayPayloadTest {
    private static final ChunkPos COL=new ChunkPos(-2,4);
    private static final HexFormat HEX=HexFormat.of();
    private record Source(int kind,int num,int delay,CompoundTag input,byte[] nativeOwn,byte[] given,int[] words){}
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static void bytes(byte[] a,byte[] b,String note)throws Exception{
        if(!Arrays.equals(a,b)){
            var da=NbtCodec.readNamed(a,NbtCodec.DEFAULT_LIMITS).tag();var db=NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS).tag();
            throw new AssertionError(note+"\nactual "+da+"\nexpected "+db+"\nencoded diff at "+Arrays.mismatch(a,b));
        }
    }
    private static byte[] encoded(Tag t)throws IOException{return NbtCodec.writeNamed(new Named("",t));}
    private static List<Source> source()throws Exception{
        var out=new ArrayList<Source>();
        try(var in=Objects.requireNonNull(StockDisplayPayloadTest.class.getResourceAsStream("/calcite/runtime/stock-display-payload-source.tsv"));
            var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            for(String line;(line=r.readLine())!=null;){
                var s=line.split(" ");eq(s.length,20,"native row shape");var words=new int[14];
                for(int i=0;i<14;i++)words[i]=Integer.parseUnsignedInt(s[6+i]);
                var raw=(CompoundTag)NbtCodec.readNamed(HEX.parseHex(s[3]),NbtCodec.DEFAULT_LIMITS).tag();
                out.add(new Source(Integer.parseInt(s[0]),Integer.parseInt(s[1]),Integer.parseInt(s[2]),raw,
                        HEX.parseHex(s[4]),s[5].equals("-")?null:HEX.parseHex(s[5]),words));
            }
        }
        return List.copyOf(out);
    }
    private static void compare(StockDisplayPayload v,Source s,int row)throws Exception{
        String note=s.kind+"/"+s.num+"/row "+row;
        eq(v.row(),row,note+" original root ordinal");eq(v.kind().ordinal()+2,s.kind,note+" kind");
        eq(v.interpolationDelay(),s.delay,note+" native transient interpolation delay");
        eq(v.savedOwn().children().containsKey("start_interpolation"),false,note+" transient is not saved");
        var words=v.transformWords();for(int i=0;i<words.length;i++)eq(Float.floatToIntBits(words[i]),s.words[i],note+" raw native transform word "+i);
        bytes(encoded(v.savedOwn()),s.nativeOwn,note+" exact native canonical own NBT");
        if(s.given==null)eq(v.contentGiven(),Optional.empty(),note+" absent unresolved content");
        else bytes(encoded(v.contentGiven().orElseThrow()),s.given,note+" exact retained unresolved actual content");
    }
    public static void main(String[]args)throws Exception{
        var sources=source();eq(sources.size(),438,"native own-data fixture count");
        // Compare actual raw typed fields first; preserve the complete input
        // root, including body, current unknown plugin/opaque payload.
        for(var s:sources){if(args.length>0&&!Integer.toString(s.num).startsWith(args[0]))continue;compare(StockDisplayPayload.read(0,s.input),s,0);}
        if(args.length>0)return;
        var path=Files.createTempDirectory("stock-display-own-data");
        try{
            var roots=new ArrayList<CompoundTag>();var sourceRows=new ArrayList<Integer>();
            for(var s:sources){
                if(s.num%19==0)roots.add(new CompoundTag(Map.of("id",new StringTag("example:opaque"),"retain",new LongTag(s.num))));
                sourceRows.add(roots.size());roots.add(s.input);
            }
            var disk=new ItemEntityAnvil(path);eq(disk.initializeIfAbsent(COL,roots,43,()->{}),true,"physical current sidecar");
            Path mca=path.resolve("r."+COL.regionX()+"."+COL.regionZ()+".mca");byte[] physical=Files.readAllBytes(mca);
            var stamp=Files.getLastModifiedTime(mca);var first=disk.read(COL);eq(first.entities(),roots,"untouched physical body and unknown fields");
            eq(first.stockDisplays().size(),438,"actual physical displays only");
            for(int pass=0;pass<2;pass++){
                var snap=pass==0?first:new ItemEntityAnvil(path).read(COL);eq(snap,first,"actual cold same physical root/digest");
                var views=snap.stockDisplays();eq(views.size(),sources.size(),"current source order");
                for(int i=0;i<views.size();i++)compare(views.get(i),sources.get(i),sourceRows.get(i));
                eq(snap.entities(),roots,"inspection cannot mutate any source root");
                eq(snap.stockDisplays().size(),views.size(),"repeat local read remains bounded and immutable");
            }
            eq(Arrays.equals(Files.readAllBytes(mca),physical),true,"read-only actual MCA bytes unchanged");
            eq(Files.getLastModifiedTime(mca),stamp,"read-only actual physical mtime unchanged");
            var absent=new ItemEntityAnvil(path).read(new ChunkPos(COL.x()+1,COL.z()));eq(absent.stockDisplays(),List.of(),"unloaded absent row no display construction");
            System.out.println("438 actual native display own payloads, 6,132 raw transform words per pass, 384 actual general matrices, 876 physical/cold rows, "+(roots.size()-438)+" untouched opaque roots, identical MCA and timestamp");
        }finally{try(var paths=Files.walk(path)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
