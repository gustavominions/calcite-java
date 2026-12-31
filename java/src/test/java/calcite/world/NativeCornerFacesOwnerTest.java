package calcite.world;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Real native persistent CornerFaces against ordinary local learned CPU fills, plus raw density equality. */
public final class NativeCornerFacesOwnerTest {
    private static final int[][] CUTS={
        {-3,5,-64,384},{-2,5,-64,384},{-3,6,-64,384},{-2,6,-64,384},
        {-3,4,-64,384},{-4,5,-32,336},{-3,5,-32,336},
        {5,5,-64,384},{-2,5,-64,384},{-3,5,-64,384},
        {1874998,-1874999,-64,384},{1874999,-1874999,-64,384}
    };
    private record Owner(NoiseTerrain terrain,StockCornerFaces faces,TerrainDensity density,StockCornerFaces rawFaces) {}
    private static Owner open(String name,long seed){
        var faces=new StockCornerFaces();
        return new Owner(new NoiseTerrain(name,seed,null,NoiseTerrain.FillScratch.faces(faces)),faces,
                new TerrainDensity(name,seed),new StockCornerFaces());
    }
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static byte[] body(NoiseTerrain.Chunk fill)throws IOException {
        var bytes=new ByteArrayOutputStream();try(var out=new DataOutputStream(bytes)){TerrainOracle.writeChunk(fill,out);}
        return bytes.toByteArray();
    }
    private static void reject(Runnable r){try{r.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("foreign face owner");}

    public static void main(String[] args)throws Exception{
        if(args.length>1)throw new IllegalArgumentException("optional native retained-face transcript");
        var nativeData=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var hash=MessageDigest.getInstance("SHA-256");var word=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        long states=0,exact=0,rawWords=0,copies=0;int frames=0,peak=0;
        for(String name:List.of("overworld","amplified","large_biomes")){
            var a=open(name,42);var b=open(name,-7365753926806909212L);
            // The raw native transcript orders complete owners; keep their own accumulators
            // while actually advancing both independent seeds at every cut.
            var transcripts=List.of(new ByteArrayOutputStream(),new ByteArrayOutputStream());
            for(int[] c:CUTS)for(int k=0;k<2;k++){
                var owner=k==0?a:b;long seed=k==0?42:-7365753926806909212L;
                var level=new NoiseTerrain.Level(c[2],c[3]);
                var got=body(owner.terrain.fillForCarving(c[0],c[1],level,null).chunk());
                var expected=body(new NoiseTerrain(name,seed).chunk(c[0],c[1],level));
                check(Arrays.equals(got,expected),"changed ordinary CPU fill "+name+Arrays.toString(c));
                var bytes=transcripts.get(k);bytes.write(word.putInt(0,got.length).array());bytes.write(got);
                // Both cuts of the native 49-plane full grid, including the
                // shorter clipped prefix and high-only segments, must keep raw bits.
                for(int y=c[2];y<c[2]+c[3];y+=192){
                    var box=new TerrainNoise.Volume(16,Math.min(192,c[2]+c[3]-y),16,c[0]<<4,y,c[1]<<4,1,1,1);
                    var raw=owner.density.densityWithFaces(owner.density.context(),box,owner.rawFaces);
                    var plain=owner.density.densityForBaseTerrain(owner.density.context(),box);
                    for(int j=0;j<raw.length;j++)check(Float.floatToRawIntBits(raw[j])==Float.floatToRawIntBits(plain[j]),"changed raw face value "+name+Arrays.toString(c)+"/"+j);
                    rawWords+=raw.length;
                }
                states+=level.height()*256;exact+=got.length;frames++;
                peak=Math.max(peak,owner.faces.retainedWords());
            }
            for(var bytes:transcripts){
                byte[] got=bytes.toByteArray();hash.update(got);
                if(nativeData!=null){byte[] expected=new byte[got.length];nativeData.get(expected);check(Arrays.equals(got,expected),"different native face-owner terrain "+name);}
            }
            for(var owner:List.of(a,b)){
                check(owner.faces.copiedWords()>0&&owner.rawFaces.copiedWords()>0,"no actual adjacent face loan");
                copies+=owner.faces.copiedWords();check(owner.faces.retainedWords()<=313600,"face table exceeds 5 × 256 KiB payload budget");
                var foreign=new TerrainDensity(name,9);var v=new TerrainNoise.Volume(16,192,16,-48,-64,80,1,1,1);
                reject(()->foreign.densityWithFaces(foreign.context(),v,owner.rawFaces));
                long before=owner.faces.copiedWords(),rawBefore=owner.rawFaces.copiedWords();
                owner.terrain.chunk(-3,5,new NoiseTerrain.Level(-64,64),(x,y,z)->0f);
                owner.terrain.chunkWithCpuCorners(-3,5,new NoiseTerrain.Level(-64,64));
                owner.density.densityVolume(owner.density.context(),v);
                check(before==owner.faces.copiedWords()&&rawBefore==owner.rawFaces.copiedWords(),"ordinary faces escaped into detached/raw/beard/given path");
            }
        }
        if(nativeData!=null)check(!nativeData.hasRemaining(),"trailing native face transcript");
        String sha=HexFormat.of().formatHex(hash.digest());
        check(frames==72&&states==6930432&&rawWords==states&&exact==769948,"incomplete native face cases");
        check(sha.equals("aa692a46229b35768044aab5051aad91fe05c55a10ae1445fc15effd6969ccb2"),"wrong pinned native face transcript: "+sha);
        System.out.printf("native retained faces: %d whole chunks, %d states, %d exact bytes, %d raw f32, %d face words copied, %d words retained; sha256 %s%n",
                frames,states,exact,rawWords,copies,peak,sha);
    }
}
