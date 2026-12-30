package calcite.world;

import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.DigestOutputStream;
import java.util.*;

/** Actual D2619 stock CPU producer and consumer; the optional native
 * witness has independently consumed the locally generated receipt. */
public final class NativeGivenFillCrossTest {
    private static final String[] PRESETS={"overworld","amplified","large_biomes","nether","end","caves","floating_islands"};
    private static final int[][] EXTENTS={{-64,384},{-64,384},{-64,384},{0,128},{0,128},{-64,192},{0,256}};
    private static final int[][] CASES={{42,-3,5},{3070,75,-75}};
    private static void require(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static void word(OutputStream out,int v)throws IOException {
        out.write(v);out.write(v>>>8);out.write(v>>>16);out.write(v>>>24);
    }
    public static void main(String[] args)throws Exception {
        boolean emit=args.length==2&&args[0].equals("--receipt");
        if(!emit&&args.length>1)throw new IllegalArgumentException("optional native transcript or --receipt path");
        ByteBuffer nativeWords=!emit&&args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
        var hash=MessageDigest.getInstance("SHA-256");var receiptHash=MessageDigest.getInstance("SHA-256");var raw=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        long queries=0,marks=0,packed=0,cells=0;
        try(OutputStream receipt=new DigestOutputStream(emit?new BufferedOutputStream(Files.newOutputStream(Path.of(args[1]))):OutputStream.nullOutputStream(),receiptHash)){
            for(int i=0;i<PRESETS.length;i++)for(var row:CASES){
                int seed=row[0],cx=row[1],cz=row[2];var level=new NoiseTerrain.Level(EXTENTS[i][0],EXTENTS[i][1]);String label=PRESETS[i]+"/"+seed;
                var model=new NoiseTerrain(PRESETS[i],seed);
                var fill=model.cpuFillReference(cx,cz,level);var at=fill.layout();var words=fill.nativeWords();
                for(int v:new int[]{level.minY(),level.height(),at.states(),at.marks(),at.markWords(),at.heights(),at.cells(),at.cellCount(),words.length})word(receipt,v);
                for(int v:words)word(receipt,v);
                packed+=words.length;cells+=at.cellCount();
                var given=model.consumeCpuFill(fill,cx,cz,level);var expected=model.chunk(cx,cz,level);
                require(Arrays.equals(given.chunk().copyBlocks(),expected.copyBlocks()),label+" fill");
                for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    require(given.chunk().oceanFloor(x,z)==expected.oceanFloor(x,z)&&given.chunk().worldSurface(x,z)==expected.worldSurface(x,z),label+" heights");
                for(int sy=level.minY()>>4;sy<level.topExclusive()>>4;sy++)require(given.chunk().fluidUpdates(sy).equals(expected.fluidUpdates(sy)),label+" marks");
                int len=level.height()*256;
                hash.update(raw.putInt(0,len).array());
                if(nativeWords!=null)require(nativeWords.getInt()==len,label+" filled length");
                var direct=model.carveFluids(cx<<4,level.minY(),cz<<4,level.topExclusive());
                for(int x=cx<<4;x<(cx<<4)+16;x++)for(int z=cz<<4;z<(cz<<4)+16;z++)for(int y=level.topExclusive()-1;y>=level.minY();y--){
                    int a=given.fluids().at(x,y,z),b=direct.at(x,y,z);boolean mark=given.fluids().marks();
                    require(mark==direct.marks()&&a==b,label+" same subsequent carve "+x+","+y+","+z);
                    // The native pre-material CPU shape uses the default stone,
                    // while Java's material caller uses stock netherrack/end stone.
                    int q=a|(mark?Integer.MIN_VALUE:0);
                    hash.update(raw.putInt(0,q).array());if(nativeWords!=null)require(nativeWords.getInt()==q,label+" native carve "+x+","+y+","+z);
                    queries++;if(mark)marks++;
                }
            }
        }
        if(nativeWords!=null)require(!nativeWords.hasRemaining(),"trailing native");
        String got=HexFormat.of().formatHex(hash.digest());
        String packedSha=HexFormat.of().formatHex(receiptHash.digest());
        require(packed==140664&&cells==1890&&queries==950272&&marks==3628&&
                packedSha.equals("a54e988792a9f79ad076185cdb3dd9773e1e9d1374f92d33d16224930b857411")&&
                got.equals("846511288c928b0cc1bc8e893a60e27a6c33ec280ace3bc10c2b3b514ccd2e11"),"pinned native receipt: "+packedSha+" / "+got);
        System.out.printf("14 given CPU fills, %d packed words, %d aquifer cells, %d native carve checks, %d schedules; SHA256 %s%n",packed,cells,queries,marks,got);
    }
}
