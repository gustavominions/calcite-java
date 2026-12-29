package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Real stock swamp hut, desert pyramid and mansion support passes from Calx. */
public final class NativeStructureSupportTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final String BIOME="minecraft:plains";
    private static int state(String name){return SurfaceAssets.state("minecraft:"+name);}
    private static int prop(String name,String key,String value){return FeatureFacts.property(state(name),key,value);}
    private static final int STONE=state("stone"),AIR=state("air"),WATER=state("water"),LAVA=state("lava"),
            BUBBLE=state("bubble_column"),BUBBLE_UP=prop("bubble_column","drag","false"),
            WET_SLAB=prop("oak_slab","waterlogged","true"),SEA=state("seagrass"),LICHEN=state("glow_lichen"),
            PLANK=state("dark_oak_planks"),COBBLE=state("cobblestone"),LOG=state("oak_log"),SAND=state("sandstone");
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static int body(int mode,int x,int y,int z){
        int kind=mode/2,top=kind==0?23:kind==1?27:31,p=(x+z+mode)&7;
        if(y<=8)return STONE;
        if(kind==2&&y==32)return PLANK;
        if(y==top)return switch(p){
            case 0->BUBBLE;case 1->BUBBLE_UP;case 2->WATER;case 3->LAVA;
            case 4->WET_SLAB;case 5->SEA;case 6->LICHEN;default->STONE;
        };
        if(y==top-1||y==top-2)return WATER;
        if(y==15&&p==0)return WET_SLAB;
        if(y==15&&p==2)return SEA;
        return AIR;
    }
    private static FeatureRegion.Chunk base(int mode,ChunkPos p){
        var states=new int[64*256];
        for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(y<<8)|(z<<4)|x]=body(mode,p.x()*16+x,y,p.z()*16+z);
        return new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,new int[256],new int[256],Collections.nCopies(4,List.<Integer>of())));
    }

    private static StructureStarts.Start mansion(int mode){
        var a=new StructureStarts.Piece("minecraft:wmp",new StructureStarts.Box(0,32,0,15,37,mode==4?15:7),-1,0,Map.of());
        var b=new StructureStarts.Piece("minecraft:wmp",new StructureStarts.Box(0,37,8,15,41,15),-1,0,Map.of());
        return new StructureStarts.Start("minecraft:mansion",0,0,0,List.of(a,b));
    }

    private static int apply(int mode,FeatureRegion r,FeatureFacts facts,boolean baseline){
        var rng=WorldgenRandom.xoroshiro(12345);
        if(mode<2){
            var box=mode==0?new StructureStarts.Box(0,24,0,6,30,8):new StructureStarts.Box(0,24,0,8,30,6);
            var piece=new StructureStarts.Piece("minecraft:tesh",box,mode==0?0:1,0,
                    Map.of("HPos",new IntTag(24),"Width",new IntTag(7),"Height",new IntTag(7),"Depth",new IntTag(9),
                            "Witch",new ByteTag((byte)1),"Cat",new ByteTag((byte)1)));
            new SwampHutPlacement(r,0,0).place(piece);
        }else if(mode<4){
            var piece=new StructureStarts.Piece("minecraft:tedp",new StructureStarts.Box(0,32,0,20,46,20),mode==2?0:3,0,
                    Map.of("HPos",new IntTag(32),"Width",new IntTag(21),"Height",new IntTag(15),"Depth",new IntTag(21),
                            "hasPlacedChest0",new ByteTag((byte)1),"hasPlacedChest1",new ByteTag((byte)1),
                            "hasPlacedChest2",new ByteTag((byte)1),"hasPlacedChest3",new ByteTag((byte)1)));
            new DesertPyramidPlacement(r,facts,0,0,42).place(piece,rng);
        }else if(baseline){
            // Exact previous mansionAfter stop predicate in the same bottom-plane scene.
            for(int x=0;x<16;x++)for(int z=0;z<(mode==4?16:8);z++)for(int y=31;y>0;y--){
                var p=new FeatureRegion.Pos(x,y,z);
                int st=r.state(p);
                if(!ChunkProperties.vanilla26_4_1().air(st)&&facts.fluid(st)==0)break;
                r.set(p,COBBLE,2);
            }
        }else StructureSupports.mansionAfter(r,mansion(mode),0,0);
        return rng.nextInt();
    }

    public static void main(String[] args)throws Exception{
        String raw=System.getenv("CALCITE_TEST_FEATURE_FACTS"),surface=System.getenv("CALCITE_TEST_SURFACE_ASSETS");
        if(raw==null||surface==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var facts=FeatureFacts.open(Path.of(raw));var assets=SurfaceAssets.open(Path.of(surface));
        var directory=Files.createTempDirectory("native-stock-supports");
        boolean baseline=args.length>0;
        int differences=0,marks=0,physical=0,added=0,classified;
        try(var in=new DataInputStream(new GZIPInputStream(Objects.requireNonNull(
                NativeStructureSupportTest.class.getResourceAsStream("/native-stock-structure-support/calx.bin.gz"))))){
            classified=Integer.reverseBytes(in.readInt());
            check(classified>37000,"native stock state registry size");
            for(int st=0;st<classified;st++){
                int want=in.readUnsignedByte();
                if(!baseline)check(want==((StructureSupports.replaceable(facts,st)?1:0)|(facts.liquid(st)?2:0)),
                        "native liquid/structure support classification "+st);
            }
            for(int mode=0;mode<6;mode++){
                var center=new ChunkPos(0,0);var local=new LinkedHashMap<ChunkPos,FeatureRegion.Chunk>();
                for(var p:FeatureDependencyPlan.window(center,1))local.put(p,base(mode,p));
                var r=FeatureRegion.withRetainedBiomes(0,0,facts,List.copyOf(local.values()),42,(x,y,z)->BIOME,assets,63,384);
                int actualDraw=apply(mode,r,facts,baseline),nativeDraw=Integer.reverseBytes(in.readInt());
                check(actualDraw==nativeDraw,"native piece RNG mode "+mode+" got "+actualDraw+" native "+nativeDraw);
                int[] expected=new int[64*256];int errors=0;
                for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int nativeState=Integer.reverseBytes(in.readInt());
                    expected[(y<<8)|(z<<4)|x]=nativeState;
                    int get=r.state(new FeatureRegion.Pos(x,y,z));
                    if(get!=nativeState){
                        if(errors<2)System.out.printf("mode %d mismatch %d,%d,%d actual %s native %s%n",mode,x,y,z,FeatureFacts.block(get),FeatureFacts.block(nativeState));
                        errors++;
                    }
                    if((nativeState==SAND||nativeState==LOG||nativeState==COBBLE)&&nativeState!=body(mode,x,y,z))added++;
                }
                differences+=errors;
                System.out.printf("mode %d whole stock piece: %d differing states%n",mode,errors);
                for(int sy=0;sy<4;sy++){
                    int n=Integer.reverseBytes(in.readInt());
                    var want=new ArrayList<Integer>();
                    for(int j=0;j<n;j++)want.add(Integer.reverseBytes(in.readInt()));
                    marks+=n;
                    if(!baseline)check(r.chunk(0,0).post.get(sy).equals(want),"native postprocessing order "+mode+" section "+sy);
                }
                if(!baseline){
                    check(errors==0,"whole native support piece differs");
                    var palettes=VanillaWorldRegistries.v26_4_1().biomes();
                    var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,palettes.size(),palettes.decode(new StringTag(BIOME)));
                    var sections=Collections.nCopies(4,quart);
                    var columns=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                    for(var e:local.entrySet()){
                        var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                        for(var p:FeatureDependencyPlan.window(e.getKey(),1))neighbors.put(p,sections);
                        var prepared=FeatureRegion.handoffPrepared(e.getKey(),e.getValue(),42,neighbors);
                        columns.put(e.getKey(),new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks()));
                    }
                    var lit=FreshStockLighting.finish(center,columns,true,SavedChunkTicks.stockOwner(),0);
                    try(var mca=AnvilRegionFile.open(directory,0,0,true)){lit.document().writeTo(mca,AnvilCompression.DEFLATE,73);}
                    try(var mca=AnvilRegionFile.openReadOnly(directory,0,0)){
                        var doc=ChunkNbtDocument.read(mca.read(center).orElseThrow());
                        check(Arrays.equals(doc.bytes(),lit.document().bytes()),"cold support document");
                        check(Arrays.equals(SavedTerrainColumns.blocks(doc,LEVEL),expected),"cold native support states");
                        physical++;
                    }
                }
            }
            check(in.read()==-1,"native support fixture exhaustion");
        }finally{try(var files=Files.walk(directory)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        check(added>0&&(!baseline?differences==0&&physical==6:differences>0),"real source witness");
        System.out.printf("stock supports: %d stock state classifications, 98304 native placed states, %d structural blocks, %d ordered marks, %d differing, %d cold FULL%n",classified,added,marks,differences,physical);
    }
}
