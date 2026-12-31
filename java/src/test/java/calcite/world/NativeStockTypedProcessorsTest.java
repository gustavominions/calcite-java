package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Original native named fossil and capped archaeology processor sources;
 * raw and typed actual detached stock template owners and physical FULLs. */
public final class NativeStockTypedProcessorsTest {
    static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static final FeatureRegion.Pos POS=new FeatureRegion.Pos(8,32,8);
    static final WorldChunk.Heightmap[] MAPS={WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
            WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES};
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static FeatureRegion blank(FeatureFacts facts){
        int[] states=new int[16384],heights=new int[256];Arrays.fill(states,0,48*256,SurfaceAssets.state("minecraft:stone"));Arrays.fill(heights,48);
        var fill=new NoiseTerrain.Chunk(LEVEL,states,heights,heights,Collections.nCopies(4,List.<Integer>of()));
        var chunks=new ArrayList<FeatureRegion.Chunk>();for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(fill));
        return FeatureRegion.withRetainedBiomes(0,0,facts,chunks,42,(x,y,z)->"minecraft:plains",null,63,64);
    }
    static boolean place(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion w,WorldgenRandom random,int kind){
        if(kind<2){
            var d=new TemplateDecoration(()->templates,facts);
            return d.fossil(SurfaceAssets.map(facts.definition("feature",kind==0?"minecraft:fossil_coal":"minecraft:fossil_diamonds")),w,random,POS);
        }
        // Exact authored rigid trail_ruins/buildings pool element. The
        // actual pool-element placement owner replaces jigsaws before its
        // named capped archaeology processors, unlike a TemplateFeature.
        var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:single_pool_element"),
                "location",new StringTag("minecraft:trail_ruins/buildings/group_hall_1"),
                "processors",new StringTag("minecraft:trail_ruins_houses_archaeology"),"projection",new StringTag("rigid")));
        var t=templates.template("minecraft:trail_ruins/buildings/group_hall_1");
        var fields=Map.<String,Tag>of("PosX",new IntTag(3),"PosY",new IntTag(32),"PosZ",new IntTag(3),
                "rotation",new StringTag("NONE"),"pool_element",element);
        var piece=new StructureStarts.Piece("minecraft:jigsaw",t.bounds(3,32,3,0,0,0),-1,0,fields);
        new StructureTemplatePlacement(templates,facts,w,0,0).place(piece,random,new FeatureRegion.Pos(3,32,3));
        return true;
    }
    static ChunkNbtDocument complete(FeatureRegion r)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();var empty=new CompoundTag(Map.of());
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,ChunkProperties.vanilla26_4_1().biomeCount(),
                VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:plains")));
        for(var at:FeatureDependencyPlan.window(CENTER,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(4,biome));
            var c=r.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,42,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),new CompoundTag(Map.of("starts",empty,"References",empty)),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        return FreshStockLighting.finishStorage(CENTER,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var dir=Path.of(path);var facts=FeatureFacts.open(dir.resolve("features.gz"));var defaults=StockStructureTemplates.open(VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar")));
        var raw=defaults.withoutNativeProcessorPrograms();var typed=defaults.withNativeProcessorPrograms();var context=blank(facts);check(context.stockDetachedFeatureBodies(),"ordinary stock typed scope");
        int programs=0;for(String id:raw.stockProcessorNames()){check(typed.processorProgram(id,facts,context)!=null,"all authored programs "+id);programs++;}
        check(programs==40&&raw.processorProgram("minecraft:fossil_rot",facts,context)==null,"verified named explicit owner only");
        var proved=Set.of("minecraft:fossil_rot","minecraft:fossil_coal","minecraft:fossil_diamonds","minecraft:trail_ruins_houses_archaeology");
        for(String id:defaults.stockProcessorNames()){
            var selected=defaults.processorProgram(id,facts,context);
            check((selected!=null)==proved.contains(id),"default only physically proved named program "+id);
            if(selected!=null)check(selected==typed.processorProgram(id,facts,context),"default uses the actual proved typed program");
        }
        check(typed.detachedWorker().processorProgram("minecraft:fossil_rot",facts,context)==typed.processorProgram("minecraft:fossil_rot",facts,context),"same immutable catalog owner");
        var held=blank(facts);held.chunk(0,0).imposter=true;
        check(typed.processorProgram("minecraft:fossil_rot",facts,held)==null,"imposter keeps original raw path");
        // Inline raw lists remain the previous interpreter even on an
        // explicitly typed catalog. This is not a named-list admission.
        var inline=Map.of("templates",List.of(Map.of("weight",1L,"data",Map.of("id","minecraft:desert_well/well","rotations",List.of("none")))),
                "processors",List.of(Map.of("processor_type","minecraft:block_rot","integrity",0.625)));
        var inlineA=blank(facts);var inlineB=blank(facts);var ra=WorldgenRandom.xoroshiro(17);var rb=WorldgenRandom.xoroshiro(17);
        check(new TemplateDecoration(()->raw,facts).template(inline,inlineA,ra,POS)==new TemplateDecoration(()->typed,facts).template(inline,inlineB,rb,POS),"inline unchanged result");
        check(ra.nextInt()==rb.nextInt(),"inline unchanged RNG");
        for(int y=0;y<64;y++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
            var at=new FeatureRegion.Pos(x,y,z);check(inlineA.state(at)==inlineB.state(at),"inline stayed raw");
        }
        // All named authored programs retain original raw positional rules,
        // including the only stock axis-aligned rule in high_rampart.
        var cap=typed.processorProgram("minecraft:high_rampart",facts,context);
        var source=SurfaceAssets.map(raw.processors("minecraft:high_rampart"));
        var maps=ClimateRouter.list(source.get("processors")).stream().map(SurfaceAssets::map).toList();
        int control=0;
        for(String block:List.of("gold_block","gilded_blackstone","stone","air"))for(int i=0;i<32;i++){
            var at=new StockStructureProcessors.Block(3+(i&7),2+i,3+(i>>3),SurfaceAssets.state("minecraft:"+block),null);
            var before=at;var interpreter=new StockStructureProcessors(facts,context);
            for(var map:maps){before=interpreter.apply(map,before,i,0,-70,0);if(before==null)break;}
            var after=cap.apply(at,i,0,-70,0,context,null);
            check(Objects.equals(before,after),"authored axis/random rule exact");control++;
        }
        check(control==128,"authored axis controls");
        byte[] fixture;try(var in=new GZIPInputStream(Objects.requireNonNull(NativeStockTypedProcessorsTest.class.getResourceAsStream("native-stock-typed-processors.bin.gz")))){fixture=in.readAllBytes();}
        var nativeInput=ByteBuffer.wrap(fixture).order(ByteOrder.LITTLE_ENDIAN);
        int blocks=0,heights=0,bes=0,cold=0;Path root=Files.createTempDirectory("stock-typed-processor");
        try{
            for(int kind=0;kind<3;kind++)for(long seed:new long[]{3,19}){
                var a=blank(facts);var b=blank(facts);var ar=WorldgenRandom.xoroshiro(seed);var br=WorldgenRandom.xoroshiro(seed);
                boolean placed=nativeInput.getInt()!=0;int next=nativeInput.getInt();
                check(place(raw,facts,a,ar,kind)==placed&&place(typed,facts,b,br,kind)==placed&&placed,"actual positive native template placement "+kind);
                check(ar.nextInt()==next&&br.nextInt()==next,"native template next RNG "+kind);
                var positions=new int[64*48*48];int i=0;
                for(int y=0;y<64;y++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
                    int expected=nativeInput.getInt();positions[i++]=expected;var at=new FeatureRegion.Pos(x,y,z);
                    check(a.state(at)==expected&&b.state(at)==expected,"native complete template block "+kind+"/"+x+","+y+","+z);blocks++;
                }
                for(var map:MAPS)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int expected=nativeInput.getInt();check(a.height(map,x,z)==expected&&b.height(map,x,z)==expected,"native template height "+kind);heights++;
                }
                byte[] bytes=new byte[nativeInput.getInt()];nativeInput.get(bytes);var nativeBes=((ListTag)NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS).tag()).elements();
                var actual=complete(b);var previous=complete(a);
                check(Arrays.equals(actual.bytes(),previous.bytes()),"typed/raw same physical FULL "+kind);
                check(((ListTag)actual.tag().children().get("block_entities")).elements().equals(nativeBes),"native full archaeology loot rows "+kind);bes+=nativeBes.size();
                Path folder=Files.createDirectory(root.resolve(kind+"-"+seed));
                try(var file=AnvilRegionFile.open(folder,0,0,true)){actual.writeTo(file,AnvilCompression.DEFLATE,1);}
                try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){
                    var reopened=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();check(Arrays.equals(reopened.bytes(),actual.bytes()),"cold same FULL bytes");
                    var body=SavedChunkFeed.decodeStock(reopened,new SavedChunkFeed.Dimension(0,4,true)).world();
                    for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)check(body.block(x,y,z)==positions[(y*48+z+16)*48+x+16],"native cold central block");
                }
                cold++;
            }
            check(!nativeInput.hasRemaining()&&bes>0,"native positive capped archaeology extent");
            System.out.println("native named processor programs "+programs+": "+blocks+" blocks, "+heights+" final heights, "+bes+" archaeology FULL block entities, "+cold+" exact cold FULLs");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
