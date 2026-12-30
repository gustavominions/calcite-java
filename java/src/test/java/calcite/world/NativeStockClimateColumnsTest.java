package calcite.world;

import calcite.wire.NbtCodec.StringTag;
import java.lang.reflect.Field;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Actual native chunk_fixed_in and SourceBiomes.at history, including exact f32 depth. */
public final class NativeStockClimateColumnsTest {
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    public static void main(String[] args)throws Exception{
        byte[] raw;
        if(args.length==1)raw=Files.readAllBytes(Path.of(args[0]));
        else if(args.length==0){try(var zip=new java.util.zip.GZIPInputStream(Objects.requireNonNull(NativeStockClimateColumnsTest.class.getResourceAsStream("stock-climate-columns-native.bin.gz")))){raw=zip.readAllBytes();}}
        else throw new IllegalArgumentException("optional raw native fixture");
        String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(sha.equals("ec7e73e65bfa907c7e3cc44aab3bb41b80f940ea3b033e91b179890eca90dc9d"),"native fixture identity");
        var in=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);
        var registry=VanillaWorldRegistries.v26_4_1().biomes();
        Field last=ClimateBiomeSource.Resolver.class.getDeclaredField("last");last.setAccessible(true);
        Field bounds=last.getType().getDeclaredField("lo");bounds.setAccessible(true);
        int chunks=0,quarts=0,points=0,rawDepth=0,colDepth=0,eligible=0;
        for(String preset:List.of("overworld","amplified","large_biomes","nether","caves","floating_islands","end"))for(long seed:new long[]{42,-47}){
            var graph=new ClimateRouter(preset,seed);
            boolean split=graph.hasDepthColumn();check(split==Set.of("overworld","amplified","large_biomes").contains(preset),"proved stock depth graph "+preset);
            if(split)eligible++;
            String list=preset.equals("nether")?"nether":"overworld";
            var source=ClimateBiomeSource.read(Map.of("type","multi_noise","preset",list));
            var fast=source.resolver(graph);var scalar=source.resolver(graph);var ctx=graph.context();
            var ids=new IdentityHashMap<long[],Integer>();for(var p:source.points())ids.put(p.lo(),ids.size());
            int min=Set.of("overworld","amplified","large_biomes","caves").contains(preset)?-64:0;
            int h=preset.equals("caves")?192:min==-64?384:256;
            for(int turn=0;turn<4;turn++){
                int cx=turn==1?81:turn==2?-1874997:-3,cz=turn==1?-27:turn==2?1874997:5;
                int low=turn==2?min+16:min,height=turn==2?64:h;
                int n=in.getInt();var actual=fast.chunk(new ChunkPos(cx,cz),low,height);
                check(actual.size()==n,"native chunk extent");int i=0;
                float[] offsets=new float[16];
                for(int s=0;s<height/16;s++)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++){
                    int qx=(cx<<2)+x,qy=(low>>2)+s*4+y,qz=(cz<<2)+z,expected=in.getInt();
                    String direct=scalar.find(scalar.climateAtQuart(qx,qy,qz));
                    String label=preset+"/"+seed+"/"+turn+"/"+i;
                    check(actual.get(i++).equals(direct)&&registry.decode(new StringTag(direct))==expected,"native climate biome "+label);
                    if(split){
                        int col=z*4+x;float d=graph.terrainValue(ctx,4,qx<<2,qy<<2,qz<<2,false);
                        if(s==0&&y==0)offsets[col]=graph.climateDepthOffset(ctx,qx,qy,qz);
                        check(Float.floatToRawIntBits(d)==Float.floatToRawIntBits(graph.climateDepthFromOffset(offsets[col],qy)),"raw scalar f32 depth "+label);
                        colDepth++;
                    }
                    quarts++;
                }
                int leaf=in.getInt();
                check(last.get(fast)==last.get(scalar)&&ids.get((long[])bounds.get(last.get(fast)))==leaf,"native final chunk leaf "+preset+"/"+seed+"/"+turn);
                for(int j=0;j<16;j++){
                    int x=(cx<<2)+(j%2)+(j==7?2048:0),z=(cz<<2)+(j%2),y=(low>>2)+(j<8?j:15-j)*7;
                    int b=in.getInt(),l=in.getInt(),nativeDepth=in.getInt();
                    String direct=scalar.find(scalar.climateAtQuart(x,y,z));String actualPoint=fast.biomeAtQuart(x,y,z);
                    float d=graph.terrainValue(ctx,4,x<<2,y<<2,z<<2,false);
                    check(direct.equals(actualPoint)&&registry.decode(new StringTag(actualPoint))==b&&last.get(fast)==last.get(scalar)
                            &&ids.get((long[])bounds.get(last.get(fast)))==l,"point/last history "+preset+"/"+turn+"/"+j);
                    check(Float.floatToRawIntBits(d)==nativeDepth,"native raw depth "+preset+"/"+seed+"/"+j+": "+Float.floatToRawIntBits(d)+" != "+nativeDepth);
                    points++;rawDepth++;
                }
                chunks++;
            }
        }
        check(!in.hasRemaining()&&chunks==56&&eligible==6&&quarts==54272&&points==896&&rawDepth==896&&colDepth==29184,"fixture coverage");
        System.out.printf("%d native chunks, %d quarts, %d post-chunk points/last leaves, %d native f32 and %d raw column depth comparisons, sha256 %s%n",chunks,quarts,points,rawDepth,colDepth,
                sha);
    }
}
