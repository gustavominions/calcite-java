package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/** All pinned stock block memberships and actual cave/village placement callers. */
public final class StockBlockMembershipTest {
    private static final String[] NAMES={"minecraft:village/plains/zombie/houses/plains_medium_house_1",
            "minecraft:village/plains/zombie/houses/plains_big_house_1"};
    private static final String[] ROT={"NONE","CLOCKWISE_90","CLOCKWISE_180","COUNTERCLOCKWISE_90"};
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),WATER=SurfaceAssets.state("minecraft:water");
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static volatile long blackhole;

    private static int terrain(int y,int x,int z,int kind){
        if(kind==0)return y<16?STONE:FeatureRegion.AIR;
        if(kind==1)return y<40?STONE:FeatureRegion.AIR;
        if(y<=24||y>=40)return STONE;
        if(y==25&&((x*3+z*5)&15)==0)return WATER;
        return FeatureRegion.AIR;
    }
    private static NoiseTerrain.Chunk body(int kind){
        int[] states=new int[24576],heights=new int[256];
        for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(y<<8)|(z<<4)|x]=terrain(y,x,z,kind);
        return new NoiseTerrain.Chunk(LEVEL,states,heights,heights,
                IntStream.range(0,6).mapToObj(i->List.<Integer>of()).toList());
    }
    private static FeatureRegion region(FeatureFacts f,NoiseTerrain.Chunk body){
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(body)).toList();
        return new FeatureRegion(0,0,f,chunks,1L,null,null,63,96);
    }
    private static StructureStarts.Piece piece(String id,int turn,int x,int z){
        var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:legacy_single_pool_element"),
                "location",new StringTag(id),"processors",new StringTag("minecraft:zombie_plains"),
                "projection",new StringTag("rigid")));
        var data=Map.<String,Tag>of("PosX",new IntTag(x),"PosY",new IntTag(24),"PosZ",new IntTag(z),
                "rotation",new StringTag(ROT[turn]),"pool_element",element);
        return new StructureStarts.Piece("minecraft:jigsaw",new StructureStarts.Box(0,1,0,15,95,15),-1,0,data);
    }
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static int edits(FeatureRegion region,int kind,boolean all,ByteArrayOutputStream out){
        int changed=0,lo=all?-16:0,hi=all?32:16;
        for(int y=0;y<96;y++)for(int z=lo;z<hi;z++)for(int x=lo;x<hi;x++){
            int state=region.state(new FeatureRegion.Pos(x,y,z));
            if(state!=terrain(y,x&15,z&15,kind)){
                word(out,x);word(out,y);word(out,z);word(out,state);changed++;
            }
        }
        word(out,Integer.MIN_VALUE);
        return changed;
    }

    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and template assets");
        var f=FeatureFacts.open(Path.of(ff));
        var ts=StockStructureTemplates.open(Path.of(bundle));
        if(args.length>0&&args[0].equals("--bench")){
            bench(f,ts,Integer.parseInt(args[1]),Integer.parseInt(args[2]));
            return;
        }
        var out=new ByteArrayOutputStream();
        var tags=f.stockBlockTagDefinitions().keySet().stream().map(SurfaceAssets::text).sorted().toList();
        int states=VanillaWorldRegistries.v26_4_1().blockStates().size();
        var bounds=new CarverProviders.Bounds(0,96,63);
        var predicates=new FeaturePredicates(f,bounds);
        boolean callerOnly=args.length==2&&args[0].equals("--caller-only");
        if(!callerOnly){
            word(out,states);
            for(int state=0;state<states;state++)word(out,FeatureFacts.blockId(state));
            word(out,tags.size());
            // The actual compiled placement predicate must use the same
            // membership as the region's direct survival/tag path.
            var guard=region(f,body(0));
            var probePos=new FeatureRegion.Pos(2,8,2);
            var held=guard.chunk(2,2);
            var explicit=predicates.read(Map.of("type","minecraft:matching_blocks",
                    "blocks",List.of("minecraft:stone","minecraft:oak_door","minecraft:water")));
            for(int state=0;state<states;state++){
                held.store(probePos,state);
                String name=FeatureFacts.block(state);
                check(explicit.at(guard,probePos)==(name.equals("minecraft:stone")||name.equals("minecraft:oak_door")
                        ||name.equals("minecraft:water")),"explicit compiled holder "+state);
            }
            check(!predicates.member(0,"minecraft:no_such_stock_tag"),"missing optional tag matched");
            try{
                predicates.read(Map.of("type","minecraft:matching_block_tag","tag","minecraft:no_such_stock_tag"));
                throw new AssertionError("missing required holder admitted");
            }catch(IllegalArgumentException expected){}
            for(String tag:tags){
                var matcher=predicates.read(Map.of("type","minecraft:matching_block_tag","tag",tag));
                for(int state=0;state<states;state+=317){
                    held.store(probePos,state);
                    check(matcher.at(guard,probePos)==predicates.member(state,tag),"compiled tag "+tag+" state "+state);
                }
                int bits=0;
                for(int state=0;state<states;state++){
                    if(predicates.member(state,tag))bits|=1<<(state&7);
                    if((state&7)==7){out.write(bits);bits=0;}
                }
            }
        }
        int prefix=8+states*4+tags.size()*(states/8);
        int houses=0,clusters=0;
        for(String name:NAMES)for(int turn=0;turn<4;turn++)for(int kind=0;kind<2;kind++){
            var r=region(f,body(kind));var rng=WorldgenRandom.xoroshiro(37);
            new StructureTemplatePlacement(ts,f,r,0,0).place(piece(name,turn,8,8),rng,new FeatureRegion.Pos(8,24,8));
            word(out,1);word(out,rng.nextInt());
            houses+=edits(r,kind,false,out);
        }
        var placed=new PlacedBlockFeature(Map.of("feature","minecraft:dripstone_cluster","placement",List.of()),f,bounds);
        for(long seed:new long[]{17,37,109}){
            var r=region(f,body(2));var rng=WorldgenRandom.xoroshiro(seed);
            boolean ok=placed.place(r,rng,new FeatureRegion.Pos(8,32,8));
            word(out,ok?1:0);word(out,rng.nextInt());
            clusters+=edits(r,2,true,out);
        }
        byte[] bytes=out.toByteArray();
        if(args.length>0){
            byte[] reference=Files.readAllBytes(Path.of(args[args.length-1]));
            if(callerOnly)reference=Arrays.copyOfRange(reference,prefix,reference.length);
            check(Arrays.equals(bytes,reference),"native differs at byte "+Arrays.mismatch(reference,bytes));
        }
        String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        if(!callerOnly)check(states==37840&&tags.size()==318&&houses==4292&&clusters==730
                &&bytes.length==1736088&&hash.equals("d0dd971e99deac210e412d4787d342d49ce10c523ee103511d3bd3b1599ce01b"),
                "pinned Calx 0a957126 block membership transcript changed: "+hash);
        System.out.printf("%d states × %d tags, %d village edits / %d cave edits, %d bytes sha256 %s%n",
                states,tags.size(),houses,clusters,bytes.length,hash);
    }

    private static void bench(FeatureFacts f,StockStructureTemplates ts,int kind,int batches){
        var body=body(kind);var outer=new FeatureRegion.Chunk(body);
        var owner=new StructureTemplatePlacement[16];
        var regions=new FeatureRegion[16];
        var rng=new WorldgenRandom[16];
        var piece=piece(NAMES[0],0,2,2);var reference=new FeatureRegion.Pos(2,24,2);
        long hash=0;
        long[] times=new long[batches];
        for(int n=-batches;n<batches;n++){
            for(int j=0;j<16;j++){
                var center=new FeatureRegion.Chunk(body);
                regions[j]=new FeatureRegion(0,0,f,List.of(outer,outer,outer,outer,center,outer,outer,outer,outer),
                        1L,null,null,63,96);
                owner[j]=new StructureTemplatePlacement(ts,f,regions[j],0,0);
                rng[j]=WorldgenRandom.xoroshiro(17+Math.abs(n)*16+j);
            }
            long start=System.nanoTime();
            for(int j=0;j<16;j++)owner[j].place(piece,rng[j],reference);
            long elapsed=System.nanoTime()-start;
            if(n>=0){
                times[n]=elapsed;
                for(int j=0;j<16;j++){
                    hash+=rng[j].nextInt();
                    for(int z=0;z<16;z++)for(int x=0;x<16;x++)hash+=regions[j].height(WorldChunk.Heightmap.WORLD_SURFACE,x,z);
                }
            }
        }
        blackhole=hash;Arrays.sort(times);
        double median=batches%2==0?(times[batches/2-1]+times[batches/2])/2e6:times[batches/2]/1e6;
        System.out.printf("%d %d %.4f %d%n",kind,16,median,hash);
    }
}
