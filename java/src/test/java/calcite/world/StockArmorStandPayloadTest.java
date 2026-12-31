package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual native ArmorStand own data, native save/reload, physical sidecars read only. */
public final class StockArmorStandPayloadTest {
    private static final ChunkPos COL=new ChunkPos(-2,4);
    private static final HexFormat HEX=HexFormat.of();
    private record Cut(CompoundTag raw,byte[] own,int flags,int[] geometry,boolean noPhysics,int[] poses){}
    private record Source(int num,int flags,int poseMode,int scaleMode,Cut original,Cut cold){}
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static void bytes(byte[] a,byte[] b,String note)throws IOException{
        if(!Arrays.equals(a,b))throw new AssertionError(note+"\nactual "+NbtCodec.readNamed(a,NbtCodec.DEFAULT_LIMITS).tag()+
                "\nexpected "+NbtCodec.readNamed(b,NbtCodec.DEFAULT_LIMITS).tag()+"\nencoded diff at "+Arrays.mismatch(a,b));
    }
    private static byte[] encoded(Tag t)throws IOException{return NbtCodec.writeNamed(new Named("",t));}
    private static Cut cut(String[]s,int raw,int own,int at)throws IOException{
        int[] g=new int[3],pose=new int[18];for(int i=0;i<3;i++)g[i]=Integer.parseUnsignedInt(s[at+1+i]);
        for(int i=0;i<18;i++)pose[i]=Integer.parseUnsignedInt(s[at+5+i]);
        return new Cut((CompoundTag)NbtCodec.readNamed(HEX.parseHex(s[raw]),NbtCodec.DEFAULT_LIMITS).tag(),
                HEX.parseHex(s[own]),Integer.parseInt(s[at]),g,Boolean.parseBoolean(s[at+4]),pose);
    }
    private static List<Source> sources()throws IOException{
        var out=new ArrayList<Source>();
        try(var in=Objects.requireNonNull(StockArmorStandPayloadTest.class.getResourceAsStream("/calcite/runtime/stock-armor-stand-payload-source.tsv"));
            var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            for(String line;(line=r.readLine())!=null;){var s=line.split(" ");eq(s.length,54,"native rows");
                out.add(new Source(Integer.parseInt(s[0]),Integer.parseInt(s[1]),Integer.parseInt(s[2]),Integer.parseInt(s[3]),cut(s,4,5,8),cut(s,6,7,31)));}
        }
        return List.copyOf(out);
    }
    private static boolean compare(StockArmorStandPayload view,Source source,Cut nativeCut,int row,String phase)throws IOException{
        String note=source.num+"/"+source.poseMode+"/"+source.scaleMode+"/"+phase;
        eq(view.row(),row,note+" ordinal");eq(view.flags(),nativeCut.flags,note+" native flags");eq(view.noPhysics(),nativeCut.noPhysics,note+" native initial noPhysics");
        var words=view.poseWords();for(int k=0;k<18;k++)eq(Float.floatToRawIntBits(words[k]),nativeCut.poses[k],note+" actual raw pose "+k);
        bytes(encoded(view.savedOwn()),nativeCut.own,note+" exact own saved subpayload");
        // Modifiers are intentionally opaque. Marker dimensions are zero
        // without reading scale; all other saved modifier geometry is fenced.
        boolean known=source.scaleMode!=7||(nativeCut.flags&16)!=0;
        eq(view.geometry().isPresent(),known,note+" neutral geometry gate");
        if(known){var g=view.geometry().orElseThrow();float[] vs={g.width(),g.height(),g.eyes()};
            for(int i=0;i<3;i++)eq(Float.floatToRawIntBits(vs[i]),nativeCut.geometry[i],note+" actual f32 geometry "+i);}
        return known;
    }
    private static int physical(Path dir,List<Source> sources,boolean nativeCold)throws Exception{
        var roots=new ArrayList<CompoundTag>();var indices=new ArrayList<Integer>();
        for(var s:sources){if(s.num%17==0)roots.add(new CompoundTag(Map.of("id",new StringTag("example:opaque_local"),"retained",new LongTag(s.num))));
            indices.add(roots.size());roots.add((nativeCold?s.cold:s.original).raw);}
        var disk=new ItemEntityAnvil(dir);eq(disk.initializeIfAbsent(COL,roots,37,()->{}),true,"actual NBT sidecar fixture");
        Path mca=dir.resolve("r."+COL.regionX()+"."+COL.regionZ()+".mca");var bytes=Files.readAllBytes(mca);var stamp=Files.getLastModifiedTime(mca);
        var first=disk.read(COL);eq(first.entities(),roots,"original physical roots/attributes/unknown data unchanged");int geom=0;
        for(int pass=0;pass<2;pass++){
            var snap=pass==0?first:new ItemEntityAnvil(dir).read(COL);eq(snap,first,"cold original physical root and digest");
            var views=snap.stockArmorStands();eq(views.size(),sources.size(),"physical ordinary stand views only");
            for(int i=0;i<views.size();i++){var s=sources.get(i);if(compare(views.get(i),s,nativeCold?s.cold:s.original,indices.get(i),"physical "+pass))geom++;}
            eq(snap.entities(),roots,"read-only owner cannot rewrite raw stand/equipment/attribute/root data");
        }
        eq(Arrays.equals(Files.readAllBytes(mca),bytes),true,"whole MCA unchanged after read-only projection");
        eq(Files.getLastModifiedTime(mca),stamp,"physical timestamp unchanged after inspection");
        eq(new ItemEntityAnvil(dir).read(new ChunkPos(COL.x()+1,COL.z())).stockArmorStands(),List.of(),"absent physical slot no stand");
        return geom;
    }
    public static void main(String[]args)throws Exception{
        var sources=sources();eq(sources.size(),192,"actual native routes");int changes=0,known=0;
        for(var s:sources){if(args.length>0&&!Integer.toString(s.num).startsWith(args[0]))continue;
            if(compare(StockArmorStandPayload.read(0,s.original.raw),s,s.original,0,"native first"))known++;
            if(compare(StockArmorStandPayload.read(0,s.cold.raw),s,s.cold,0,"native actual saved-to-cold"))known++;
            if(!Arrays.equals(s.original.own,s.cold.own))changes++;
        }
        if(args.length>0)return;
        var dir=Files.createTempDirectory("stock-armor-stand-own-data");
        try{
            int geom=physical(dir.resolve("original"),sources,false)+physical(dir.resolve("native-saved"),sources,true);
            eq(geom,known*2,"exact detached initial geometry both physical reads");
            System.out.println("192 actual native armor stand routes, 384 initial/cold native own payloads, 6,912 exact raw pose words per pass, "+changes+" native saved-to-cold pose changes, "+known+" known neutral geometries and "+(384-known)+" opaque modifier geometry refusals, 768 physical/cold views with 24 opaque roots retained, entire MCA bytes and mtime unchanged");
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
