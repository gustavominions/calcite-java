package calcite.world;

import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Native template_piece rebuilds a retained stock template box when placing it. */
public final class NativeStockTemplateBoundsTest {
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,96);
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),WATER=SurfaceAssets.state("minecraft:water"),AIR=FeatureRegion.AIR;
    private static final String BIOME="minecraft:plains";
    private static final String[] NAMES={"minecraft:igloo/top","minecraft:shipwreck/rightsideup_fronthalf","minecraft:underwater_ruin/warm_1"};
    private static final String[] PIECES={"minecraft:iglu","minecraft:shipwreck","minecraft:orp"};
    private static final String[] STARTS={"minecraft:igloo","minecraft:shipwreck_beached","minecraft:ocean_ruin_warm"};
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static int word(DataInputStream in)throws IOException{return Integer.reverseBytes(in.readInt());}
    private static StructureStarts.Box box(DataInputStream in)throws IOException{
        return new StructureStarts.Box(word(in),word(in),word(in),word(in),word(in),word(in));
    }
    private static FeatureRegion.Chunk base(int kind,ChunkPos p){
        int[] states=new int[96*256],floor=new int[256],surface=new int[256];
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            int i=(z<<4)|x,h=40+(((p.x()*16+x)*7+(p.z()*16+z)*3)&7);
            floor[i]=h;surface[i]=kind==2?60:h;
            for(int y=0;y<96;y++)states[(y<<8)|i]=y<h?STONE:kind==2&&y<60?WATER:AIR;
        }
        return new FeatureRegion.Chunk(new NoiseTerrain.Chunk(LEVEL,states,floor,surface,Collections.nCopies(6,List.<Integer>of())));
    }
    private static StructureStarts.Piece piece(int kind,StructureStarts.Box old){
        int x=kind==0?4:kind==1?1:3,z=kind==0?4:kind==1?2:3;
        var data=new LinkedHashMap<String,Tag>();
        data.put("TPX",new IntTag(x));data.put("TPY",new IntTag(90));data.put("TPZ",new IntTag(z));
        data.put("Template",new StringTag(NAMES[kind]));
        data.put("Rot",new StringTag(kind==1?"CLOCKWISE_90":"NONE"));
        if(kind==1){data.put("isBeached",new ByteTag((byte)1));data.put("height_adjusted",new ByteTag((byte)0));}
        if(kind==2){data.put("Integrity",new FloatTag(.8f));data.put("BiomeType",new StringTag("WARM"));data.put("IsLarge",new ByteTag((byte)0));}
        return new StructureStarts.Piece(PIECES[kind],old,-1,0,data);
    }
    private static StructureStarts.Piece apply(int kind,StructureStarts.Piece input,FeatureRegion r,FeatureFacts f,
                                               StockStructureTemplates ts,WorldgenRandom random){
        return switch(kind){
            case 0->new IglooPlacement(ts,f,r,0,0).place(input,random);
            case 1->new ShipwreckPlacement(ts,f,r,0,0).place(input,random);
            default->new OceanRuinPlacement(ts,f,r,0,0,42).place(input,random);
        };
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null){System.out.println("needs stock feature facts and bundle");System.exit(77);}
        var f=FeatureFacts.open(Path.of(ff));var ts=StockStructureTemplates.open(Path.of(bundle));
        var folder=Files.createTempDirectory("native-stock-template-bounds");
        boolean baseline=args.length>0;
        int states=0,differing=0,boundsWrong=0,saved=0;
        try(var in=new DataInputStream(new GZIPInputStream(Objects.requireNonNull(
                NativeStockTemplateBoundsTest.class.getResourceAsStream("/native-stock-template-bounds/calx.bin.gz"))))){
            for(int kind=0;kind<3;kind++)for(int stale=0;stale<2;stale++){
                var input=piece(kind,box(in));var want=box(in);
                int nativeY=word(in),adjusted=word(in),next=word(in);
                var at=new ChunkPos(0,0);var local=new LinkedHashMap<ChunkPos,FeatureRegion.Chunk>();
                for(var p:FeatureDependencyPlan.window(at,1))local.put(p,base(kind,p));
                var r=FeatureRegion.withRetainedBiomes(0,0,f,List.copyOf(local.values()),42,(x,y,z)->BIOME,null,63,96);
                var random=WorldgenRandom.xoroshiro(27);
                var got=apply(kind,input,r,f,ts,random);
                int javaY=((IntTag)got.extra().get("TPY")).value();
                int javaAdjusted=got.extra().get("height_adjusted") instanceof ByteTag b?b.value():0;
                boolean exactBox=got.box().equals(want)&&javaY==nativeY&&javaAdjusted==adjusted;
                if(!exactBox)boundsWrong++;
                int[] expected=new int[96*256];int errors=0;
                for(int y=0;y<96;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int expectedState=word(in);
                    expected[(y<<8)|(z<<4)|x]=expectedState;
                    if(r.state(new FeatureRegion.Pos(x,y,z))!=expectedState)errors++;
                    states++;
                }
                differing+=errors;
                System.out.printf("kind %d stale %d expected box %s got %s, %d differing states%n",kind,stale,want,got.box(),errors);
                int rng=random.nextInt();
                if(!baseline){
                    check(exactBox&&errors==0&&rng==next,"actual native template geometry");
                    var palette=VanillaWorldRegistries.v26_4_1().biomes();
                    var q=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,palette.size(),palette.decode(new StringTag(BIOME)));
                    var sections=Collections.nCopies(6,q);
                    var all=new LinkedHashMap<ChunkPos,FreshStockDecoration.Column>();
                    var empty=new CompoundTag(Map.of());
                    var start=new StructureStarts.Start(STARTS[kind],0,0,List.of(got));
                    for(var row:local.entrySet()){
                        var neighbors=new LinkedHashMap<ChunkPos,List<RuntimePalette>>();
                        for(var p:FeatureDependencyPlan.window(row.getKey(),1))neighbors.put(p,sections);
                        var body=row.getValue();
                        var prepared=FeatureRegion.handoffPrepared(row.getKey(),body,42,neighbors);
                        var structures=new CompoundTag(Map.of("starts",row.getKey().equals(at)?
                                new CompoundTag(Map.of(STARTS[kind],start.tag())):empty,"References",empty));
                        all.put(row.getKey(),new FreshStockDecoration.Column(prepared.terrain(),prepared.ticks(),structures,
                                FeatureRegion.blockEntityTags(body),FeatureRegion.entityTags(row.getKey(),body),body.savedPois()));
                    }
                    var lit=FreshStockLighting.finishStorage(at,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock());
                    var doc=lit.document();
                    try(var file=AnvilRegionFile.open(folder,0,0,false)){doc.writeTo(file,AnvilCompression.DEFLATE,73);}
                    try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){
                        var cold=ChunkNbtDocument.read(file.read(at).orElseThrow());
                        check(Arrays.equals(cold.bytes(),doc.bytes()),"cold template start");
                        var root=(CompoundTag)cold.tag().children().get("structures");
                        var starts=(CompoundTag)root.children().get("starts");
                        var actual=(CompoundTag)starts.children().get(STARTS[kind]);
                        var piece=(CompoundTag)((ListTag)actual.children().get("Children")).elements().getFirst();
                        check(piece.children().get("BB").equals(want.tag()),"cold native canonical box");
                        check(Arrays.equals(SavedTerrainColumns.blocks(cold,LEVEL),expected),"cold actual native structure");
                        saved++;
                    }
                }
            }
            check(in.read()==-1,"complete native bounds fixture");
        }finally{try(var files=Files.walk(folder)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        check(baseline?boundsWrong>=3:boundsWrong==0&&differing==0&&saved==6,"native box witness");
        System.out.printf("native stock template boxes: %d states, %d differing, %d wrong boxes, %d cold FULL%n",states,differing,boundsWrong,saved);
    }
}
