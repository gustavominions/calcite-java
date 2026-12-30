package calcite.world;

import calcite.test.StandaloneSkip;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native CPU terrain fill and the stock structure-world first occupied query. */
public final class StockBaseHeightTest {
    private static final String[] NAMES={"overworld","amplified","large_biomes","nether","end","caves","floating_islands"};
    private static final int[][] CASES={{42,-3,5,-64,320},{3070,75,-75,-96,96},{-47,-17,3,96,176},{1,-6,11,320,352}};
    private static final class Words {
        final ByteBuffer nativeWords,word=ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN);
        final MessageDigest hash;
        long mismatches,bytes,states,heights,marks,columns,queries;
        Words(String[] args)throws Exception{
            if(args.length>1)throw new IllegalArgumentException("one native transcript at most");
            nativeWords=args.length==1?ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN):null;
            hash=MessageDigest.getInstance("SHA-256");
        }
        void check(int actual,String kind,String key){
            word.putInt(0,actual);hash.update(word.array());bytes+=4;
            if(nativeWords!=null){int expected=nativeWords.getInt();if(actual!=expected){
                if(mismatches++<20)System.err.printf("%s/%s %d != %d%n",key,kind,actual,expected);
            }}
        }
    }
    public static void main(String[] args)throws Exception {
        String sa=System.getenv("CALCITE_TEST_SURFACE_ASSETS"),pa=System.getenv("CALCITE_TEST_STRUCTURE_ASSETS");
        if(sa==null||pa==null)StandaloneSkip.missing("verified stock surface and structure assets");
        var surface=SurfaceAssets.open(Path.of(sa));var structures=StructureAssets.open(Path.of(pa));
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        var w=new Words(args);
        for(String preset:NAMES)for(int[] c:CASES){
            int seed=c[0],cx=c[1],cz=c[2],low=c[3],height=c[4]-low;
            var level=new NoiseTerrain.Level(low,height);var model=new NoiseTerrain(preset,seed);
            var starts=new StructureStarts(surface,structures,new StructurePlacements(structures,preset,seed,source),seed,preset,level,source);
            var plain=model.stoneChunk(cx,cz,level,null);String key=preset+"/"+seed+"/"+cx+"/"+cz+"/"+low+"/"+height;
            w.check(height*256,"size",key);
            for(int state:plain.copyBlocks()){w.check(state,"filled",key);w.states++;}
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                w.check(plain.oceanFloor(x,z),"floor",key);w.check(plain.worldSurface(x,z),"surface",key);w.heights+=2;
            }
            for(int sy=low>>4;sy<(low+height)>>4;sy++){
                var rows=plain.fluidUpdates(sy);w.check(rows.size(),"mark count",key);for(int p:rows){w.check(p,"mark",key);w.marks++;}
            }
            for(int i=0;i<32;i++){
                int x=(cx<<4)+(i*7&15),z=(cz<<4)+((i*11+i/16)&15);
                var column=model.stoneColumn(x,z,level);
                w.check(column.minY(),"column min",key);w.check(column.height(),"column height",key);
                for(int y=column.minY();y<column.minY()+column.height();y++){w.check(column.state(y),"column",key);w.columns++;}
                w.check(starts.first(x,z,true)+1,"structure floor "+i,key);
                w.check(starts.first(x,z,false)+1,"structure surface "+i,key);w.queries+=2;
            }
        }
        if(w.nativeWords!=null&&w.nativeWords.hasRemaining())throw new AssertionError("native trailing bytes");
        String got=HexFormat.of().formatHex(w.hash.digest());
        System.out.printf("28 whole stock fills, %d states, %d WG heights, %d ordered marks, %d column states, %d structure heights; %d bytes sha256 %s; %d mismatches%n",
            w.states,w.heights,w.marks,w.columns,w.queries,w.bytes,got,w.mismatches);
        if(w.mismatches!=0||w.bytes!=5415072||w.queries!=1792||!got.equals("16444e3245571dda0f91071b6b71e93b4b90c9682270d855c39eec09c729250a"))
            throw new AssertionError("native terrain divergence");
    }
}
