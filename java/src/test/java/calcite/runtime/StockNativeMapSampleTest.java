package calcite.runtime;

import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Actual native MapData.update on a repeated held-palette fixture,
 * then the existing Java local raster owner over identical cold bodies.
 * This is a deterministic local read adapter, not a chunk-loading path. */
public final class StockNativeMapSampleTest {
    static final String DIM="minecraft:overworld";
    static final ChunkProperties PROPS=ChunkProperties.vanilla26_4_1();
    static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static void check(boolean v,String msg){if(!v)throw new AssertionError(msg);}
    static int state(String id){return R.blockStates().decode(new StringTag("minecraft:"+id));}
    static int state(String id,Map<String,String> props){
        var m=new LinkedHashMap<String,Tag>();props.forEach((k,v)->m.put(k,new StringTag(v)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+id),"properties",new CompoundTag(m))));
    }
    static WorldChunk body(int p,ChunkProperties props){
        var c=new WorldChunk(-64,24,props);
        int stone=state("stone"),dirt=state("dirt"),grass=state("grass_block"),sand=state("sand"),glass=state("glass"),water=state("water"),lava=state("lava");
        int top=state("oak_slab",Map.of("type","top","waterlogged","true")),
                bottom=state("oak_slab",Map.of("type","bottom","waterlogged","true"));
        int[] colors={stone,dirt,grass,sand};
        for(int x=0;x<16;x++)for(int z=0;z<16;z++){
            int n=(x*17+z*23+p*7)%32,y=-56+n*2,color=colors[(x+2*z)%4];
            switch(p){
                case 0 -> {if(n%7!=0)c.setBlock(x,y,z,color);}
                case 1 -> {c.setBlock(x,y,z,color);c.setBlock(x,64+(n%4)*16,z,glass);}
                case 2 -> {
                    if(n%5==0)c.setBlock(x,-64,z,water);
                    else{
                        int depth=1+n%9;
                        for(int dy=0;dy<depth;dy++)c.setBlock(x,y-dy,z,n%3==0||n%4==0&&dy==1?lava:water);
                        if(n%6==0)c.setBlock(x,y,z,top);
                        if(n%6==1)c.setBlock(x,y,z,bottom);
                    }
                }
                case 3 -> {
                    c.setBlock(x,-64,z,n%3==0?glass:color);
                    if(n%4==0)c.setBlock(x,-63,z,glass);
                    if(n%5==0)c.setBlock(x,-16,z,glass);
                }
                default -> {
                    c.setBlock(x,y,z,color);
                    for(int gy=y+1;gy<y+35;gy++)c.setBlock(x,gy,z,glass);
                }
            }
        }
        c.primeHeightmaps(Set.of(WorldChunk.Heightmap.WORLD_SURFACE));
        return c;
    }
    static List<byte[]> reference()throws IOException{
        var rows=new ArrayList<byte[]>();
        try(var raw=Objects.requireNonNull(StockNativeMapSampleTest.class.getResourceAsStream("native-stock-map-sample.tsv.gz"));
            var in=new BufferedReader(new InputStreamReader(new GZIPInputStream(raw),StandardCharsets.US_ASCII))){
            String line;while((line=in.readLine())!=null){
                var h=line.split(" ");eq(Integer.parseInt(h[0]),rows.size()/5);eq(Integer.parseInt(h[1]),rows.size()%5);
                byte[] colors=new byte[16384];for(int i=0;i<colors.length;i++)colors[i]=(byte)Integer.parseInt(in.readLine());
                rows.add(colors);
            }
        }
        eq(rows.size(),25);return rows;
    }
    static byte[] raster(WorldChunk c,int scale,StockFluidFacts facts){
        var m=new StockMapScaling.MapData(DIM,0,0,scale,true,false,false);
        check(m.dryRasterSource(),"fixture map source");
        var pose=new StockLockedMapDelivery.Pose("fixture",DIM,-3.25,9.75,0,false);
        byte[] pixels=new byte[16384];
        for(int step=1;step<=16;step++){
            var cut=StockDryMapRaster.draw(m,pixels,pose,step,
                    (dim,x,z,s)->c.stockMapPixel(x&15,z&15,s,facts));
            check(cut!=null,"fully known local fixture raster refused");pixels=cut.colors();
        }
        return pixels;
    }
    static ChunkNbtDocument doc(ChunkPos at,WorldChunk c){
        var d=ChunkNbtDocument.createFull(at,-4);
        for(int sy=-4;sy<20;sy++){
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,PROPS.stateCount(),0);
            for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int id=c.block(x,(sy<<4)+y,z);if(id!=0)blocks.set(x,y,z,id);
            }
            var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,PROPS.biomeCount(),PROPS.plainsBiome());
            d=d.withSection(ChunkSectionNbt.create(sy).withPalette(blocks.kind(),R.blockStates(),blocks)
                    .withPalette(biomes.kind(),R.biomes(),biomes));
        }
        var fields=new LinkedHashMap<>(d.tag().children());var maps=new LinkedHashMap<String,Tag>();
        for(var kind:List.of(WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
                WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES))
            maps.put(kind.name(),new LongArrayTag(c.heightWords(kind)));
        fields.put("Heightmaps",new CompoundTag(maps));
        return d.withTag(new CompoundTag(fields));
    }
    static WorldChunk cold(Path root,ChunkPos at,WorldChunk c)throws Exception{
        var before=doc(at,c);
        try(var m=AnvilRegionFile.open(root,at.regionX(),at.regionZ(),true)){before.writeTo(m,AnvilCompression.DEFLATE,1);}
        try(var m=AnvilRegionFile.openReadOnly(root,at.regionX(),at.regionZ())){
            var recovered=ChunkNbtDocument.readFrom(m,at).orElseThrow();
            check(Arrays.equals(before.bytes(),recovered.bytes()),"cold document changed");
            return SavedChunkFeed.decodeStockForLighting(recovered,BOUNDS).world();
        }
    }
    static void tall(StockFluidFacts facts){
        var reb=PROPS.withBiomeRegistry(PROPS.biomeCount()+1,PROPS.plainsBiome());
        var a=new WorldChunk(-2032,254,PROPS);var b=new WorldChunk(-2032,254,reb);
        int glass=state("glass"),stone=state("stone");
        for(var c:List.of(a,b)){
            c.setBlock(0,-2032,0,stone);c.setBlock(0,2000,0,glass);c.setBlock(15,-2031,15,glass);c.setBlock(15,1984,15,glass);
        }
        for(int s=0;s<=4;s++){int size=1<<s;eq(a.stockMapPixel(0,0,s,facts),b.stockMapPixel(0,0,s,facts));
            eq(a.stockMapPixel(16-size,16-size,s,facts),b.stockMapPixel(16-size,16-size,s,facts));}
        var custom=new WorldChunk(-64,24,PROPS.withAppendedStates(List.of(new ChunkProperties.CustomState(false,false,false,false,true))));
        eq(custom.stockMapPixel(0,0,0,facts),Optional.empty());
        eq(a.stockMapPixel(1,0,1,facts),Optional.empty());eq(a.stockMapPixel(0,0,5,facts),Optional.empty());
    }
    static void exact(StockFluidFacts facts,Path dir)throws Exception{
        var refs=reference();var digest=MessageDigest.getInstance("SHA-256");int samples=0;
        var rebound=PROPS.withBiomeRegistry(PROPS.biomeCount()+1,PROPS.plainsBiome());
        for(int p=0;p<5;p++){
            var src=body(p,PROPS);var old=body(p,rebound);var saved=cold(dir,new ChunkPos(-33+p,31-p),src);
            for(int s=0;s<=4;s++){
                int size=1<<s;
                for(int x=0;x<16;x+=size)for(int z=0;z<16;z+=size){
                    var want=old.stockMapPixel(x,z,s,facts);
                    eq(src.stockMapPixel(x,z,s,facts),want);eq(saved.stockMapPixel(x,z,s,facts),want);
                    // Refused no-facts wet paths must not poison reusable tally.
                    eq(src.stockDryMapPixel(x,z,s),old.stockDryMapPixel(x,z,s));
                    eq(src.stockMapPixel(x,z,s,facts),want);samples++;
                }
                byte[] expected=refs.get(p*5+s),result=raster(saved,s,facts);
                if(!Arrays.equals(expected,result)){
                    int at=Arrays.mismatch(expected,result);
                    throw new AssertionError("native raster differs profile="+p+" scale="+s+" index="+at+" expected="+(expected[at]&255)+" actual="+(result[at]&255));
                }
                check(Arrays.equals(raster(src,s,facts),expected),"live body raster differs");
                digest.update(result);
            }
        }
        eq(samples,1705);tall(facts);
        String sha=HexFormat.of().formatHex(digest.digest());
        eq(sha,"61cf058f4317c70f09d49402671792145ea759a0e6d479532078150dd2a0a3f9");
        System.out.println("25 actual native 16-turn rasters, 409600 exact bytes; "+samples+" aligned source samples live/scalar/cold; 5 physical cold columns; SHA="+sha);
    }
    public static void main(String[] args)throws Exception{
        String path=args.length>0?args[0]:System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null)throw new IllegalArgumentException("pinned stock feature facts path required");
        var dir=Files.createTempDirectory("native-stock-map-samples");var facts=StockFluidFacts.open(Path.of(path));
        try{exact(facts,dir);}
        finally{try(var all=Files.walk(dir)){for(var p:all.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
