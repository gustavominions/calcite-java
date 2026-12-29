package calcite.world;

import java.util.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
import java.security.MessageDigest;
import calcite.world.FeatureRegion.Pos;
import calcite.wire.NbtCodec.StringTag;

/** Native spike_height and float_between lengths through the real registered cave feature. */
public final class NativeLargeSpeleothemTest {
    private static final String BIOME="minecraft:dripstone_caves";
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final int[] DRAWS={16777212,7456538,10324438,12582908,0,8388608};
    private static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    private record Shape(int radius,int[][][] heights,int draws){}

    private static Shape[] nativeRows(boolean baseline)throws Exception{
        var shapes=new Shape[6];int differing=0,rows=0,columns=0;
        try(var in=new BufferedReader(new InputStreamReader(new java.util.zip.GZIPInputStream(Objects.requireNonNull(
                NativeLargeSpeleothemTest.class.getResourceAsStream("/calcite/world/native-large-speleothem-calx.csv.gz"))),StandardCharsets.US_ASCII))){
            for(int m=0;m<6;m++){
                var head=in.readLine().split("\\|");int radius=Integer.parseInt(head[2]);
                check(head[0].equals("case")&&Integer.parseInt(head[1])==m,"native shapes");
                int[][][] lengths=new int[2][2*radius+1][2*radius+1];
                for(int side=0;side<2;side++)for(int dx=-radius;dx<=radius;dx++)for(int dz=-radius;dz<=radius;dz++){
                    if(dx*dx+dz*dz>radius*radius)continue;
                    var row=in.readLine().split(",");int before=Integer.parseInt(row[3]),after=Integer.parseInt(row[4]);
                    check(Integer.parseInt(row[0])==side&&Integer.parseInt(row[1])==dx&&Integer.parseInt(row[2])==dz,"native column indices");
                    if(before>0){
                        float draw=DRAWS[m]*0x1.0p-24f;
                        if(!baseline)check(LargePointedCave.shortenedHeight(before,draw)==after,"exact native variation");
                        if((int)(before*(.8f+draw*.2f))!=after)differing++;
                    }
                    lengths[side][dx+radius][dz+radius]=after;columns++;
                }
                var tail=in.readLine().split("\\|");
                shapes[m]=new Shape(radius,lengths,Integer.parseInt(tail[1]));
            }
            String line;
            while((line=in.readLine())!=null){
                var p=line.split(",");int h=Integer.parseInt(p[0]),draw=Integer.parseInt(p[1]),bits=Integer.parseUnsignedInt(p[2]),result=Integer.parseInt(p[3]);
                float sample=draw*0x1.0p-24f;
                check(Float.floatToRawIntBits(sample*(1f-.8f)+.8f)==bits,"native f32 subtraction/multiply/add");
                if(!baseline)check(LargePointedCave.shortenedHeight(h,sample)==result,"native integer length");
                if((int)(h*(.8f+sample*.2f))!=result)differing++;
                rows++;
            }
        }
        check(rows==1200&&differing>0,"real previous arithmetic mismatch");
        System.out.println("Native large speleothem: "+columns+" directional columns, "+rows+" f32 scaling rows, "+differing+" legacy off-by-one lengths");
        return shapes;
    }

    /** A legal detached random tape: stock radius, the four uniform providers,
     * then a 0.0 shrink coin and the selected legal nextFloat for each nonzero height. */
    private static final class Tape implements WorldRandomBits {
        final int radius,draw;
        int calls;
        Tape(int radius,int draw){this.radius=radius;this.draw=draw;}
        public void setSeed(long seed){throw new AssertionError("unexpected reseed");}
        public int nextBits(int n){
            int i=calls++;
            if(i==0){check(n==31,"radius draw");return radius-3;}
            check(n==24,"unexpected random draw "+n);
            if(i<=4)return (i%2==0)?12582912:0;
            return (i%2==1)?0:draw;
        }
    }

    private static void physical(Shape[] shapes,boolean baseline)throws Exception{
        String raw=System.getenv("CALCITE_TEST_FEATURE_FACTS"),asset=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(raw==null||asset==null)return;
        var facts=FeatureFacts.open(Path.of(raw));var surface=SurfaceAssets.open(Path.of(asset));
        var settings=new FlatWorldSettings(List.of(new FlatWorldSettings.Layer(1,"minecraft:bedrock"),
                new FlatWorldSettings.Layer(36,"minecraft:stone"),new FlatWorldSettings.Layer(55,"minecraft:air"),
                new FlatWorldSettings.Layer(36,"minecraft:stone")),BIOME,List.of(),true,false);
        var feature=new PlacedBlockFeature(Map.of("feature","minecraft:large_dripstone","placement",List.of()),facts,
                new CarverProviders.Bounds(-64,384,63));
        int bedrock=SurfaceAssets.state("minecraft:bedrock"),stone=SurfaceAssets.state("minecraft:stone"),
            drip=SurfaceAssets.state("minecraft:dripstone_block"),air=FeatureRegion.AIR;
        var folder=Files.createTempDirectory("native-large-drip");var hash=MessageDigest.getInstance("SHA-256");
        int errors=0,blocks=0,placed=0;
        try{
            for(int m=0;m<6;m++){
                var at=new ChunkPos(m-3,2-m);int cx=at.x()*16,cz=at.z()*16;var shape=shapes[m];
                var local=new LinkedHashMap<ChunkPos,FeatureRegion.Chunk>();
                for(var p:FeatureDependencyPlan.window(at,1))local.put(p,new FeatureRegion.Chunk(settings.terrain(LEVEL,true)));
                var region=FeatureRegion.withRetainedBiomes(at.x(),at.z(),facts,List.copyOf(local.values()),42L+m,(x,y,z)->BIOME,surface,63,384);
                var tape=new Tape(shape.radius,DRAWS[m]);
                check(feature.place(region,new WorldgenRandom(tape),new Pos(cx+8,0,cz+8)),"registered large dripstone refused");
                check(tape.calls==5+shape.draws,"native random draw order "+m+" got "+tape.calls+" expected "+(5+shape.draws));
                var biomes=VanillaWorldRegistries.v26_4_1().biomes();
                var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,biomes.size(),biomes.decode(new StringTag(BIOME)));
                var sections=Collections.nCopies(24,quart);var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                for(var entry:local.entrySet()){
                    var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                    for(var p:FeatureDependencyPlan.window(entry.getKey(),1))neighbors.put(p,sections);
                    var prepared=FeatureRegion.handoffPrepared(entry.getKey(),entry.getValue(),42L+m,neighbors);
                    columns.put(entry.getKey(),new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
                }
                var built=FreshStockLighting.finish(at,columns,true,SavedChunkTicks.stockOwner(),0);
                try(var file=AnvilRegionFile.open(folder,at.x()>>5,at.z()>>5,true)){built.document().writeTo(file,AnvilCompression.DEFLATE,73);}
                try(var file=AnvilRegionFile.openReadOnly(folder,at.x()>>5,at.z()>>5)){
                    var cold=ChunkNbtDocument.read(file.read(at).orElseThrow());
                    check(Arrays.equals(cold.bytes(),built.document().bytes()),"cold physical dripstone bytes");
                    int[] states=SavedTerrainColumns.blocks(cold,LEVEL);
                    for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int expected=y==-64?bedrock:y<=-28||y>=28&&y<64?stone:air;
                        int dx=x-8,dz=z-8,rad=shape.radius;
                        if(Math.abs(dx)<=rad&&Math.abs(dz)<=rad&&y>-28&&y<28){
                            if(y>28-shape.heights[0][dx+rad][dz+rad]||y<-28+shape.heights[1][dx+rad][dz+rad])
                                expected=drip;
                        }
                        int state=states[((y+64)<<8)|(z<<4)|x];
                        if(state!=expected){errors++;if(!baseline)throw new AssertionError("native physical state at "+m+" "+x+","+y+","+z+" expected "+expected+" got "+state);}
                        if(state==drip)placed++;
                        hash.update((byte)(state>>8));hash.update((byte)state);
                        blocks++;
                    }
                }
            }
        }finally{try(var paths=Files.walk(folder)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}}
        check(placed>0&&blocks==589824&&(!baseline||errors>0),"native real geometry evidence");
        System.out.println("Actual large_dripstone: "+placed+" placed blocks, "+errors+" native differences, "+blocks+" states in 6 cold FULL chunks SHA "+HexFormat.of().formatHex(hash.digest()));
    }
    public static void main(String[] args)throws Exception{boolean baseline=args.length>0;physical(nativeRows(baseline),baseline);}
}
