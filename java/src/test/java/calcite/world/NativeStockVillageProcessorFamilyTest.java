package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Complete ordinary authored legacy village pool elements, raw vs typed
 * named processors and original native template pipeline in physical FULLs. */
public final class NativeStockVillageProcessorFamilyTest {
    static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    static final ChunkPos CENTER=new ChunkPos(0,0);
    static final WorldChunk.Heightmap[] MAPS={WorldChunk.Heightmap.WORLD_SURFACE,WorldChunk.Heightmap.OCEAN_FLOOR,
            WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES};
    record Spec(String processor,String location,String biome,boolean rigid){}
    static final List<Spec> SPECS=List.of(
        new Spec("farm_desert","village/desert/houses/desert_farm_1","desert",true),
        new Spec("farm_plains","village/plains/houses/plains_large_farm_1","plains",true),
        new Spec("farm_savanna","village/savanna/houses/savanna_small_farm","savanna",true),
        new Spec("farm_snowy","village/snowy/houses/snowy_farm_2","snowy_plains",true),
        new Spec("farm_taiga","village/taiga/houses/taiga_large_farm_2","taiga",true),
        new Spec("mossify_10_percent","village/taiga/houses/taiga_small_house_4","taiga",true),
        new Spec("mossify_20_percent","village/plains/town_centers/plains_fountain_01","plains",true),
        new Spec("mossify_70_percent","village/plains/houses/plains_meeting_point_4","plains",true),
        new Spec("street_plains","village/plains/streets/corner_01","plains",false),
        new Spec("street_savanna","village/savanna/streets/corner_01","savanna",false),
        new Spec("street_snowy_or_taiga","village/snowy/streets/corner_01","snowy_plains",false));
    static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    static FeatureRegion blank(FeatureFacts facts,String biome){
        int stone=SurfaceAssets.state("minecraft:stone"),dirt=SurfaceAssets.state("minecraft:dirt"),grass=SurfaceAssets.state("minecraft:grass_block");
        var chunks=new ArrayList<FeatureRegion.Chunk>();
        for(int i=0;i<9;i++){
            int[] states=new int[16384],heights=new int[256];
            for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                int top=29+(x+3*z+i)%4;heights[x+(z<<4)]=top+1;
                for(int y=0;y<=top;y++)states[(y<<8)|(z<<4)|x]=y==top?grass:y>=top-2?dirt:stone;
            }
            var filled=new NoiseTerrain.Chunk(LEVEL,states,heights.clone(),heights,Collections.nCopies(4,List.<Integer>of()));
            chunks.add(new FeatureRegion.Chunk(filled));
        }
        return FeatureRegion.withRetainedBiomes(0,0,facts,chunks,42,(x,y,z)->"minecraft:"+biome,null,63,64);
    }
    static void place(StockStructureTemplates templates,FeatureFacts facts,FeatureRegion region,WorldgenRandom random,Spec spec,int turn){
        int x=turn==0?3:12,y=32,z=3;
        var element=new CompoundTag(Map.of("element_type",new StringTag("minecraft:legacy_single_pool_element"),
            "location",new StringTag("minecraft:"+spec.location),"processors",new StringTag("minecraft:"+spec.processor),
            "projection",new StringTag(spec.rigid?"rigid":"terrain_matching")));
        var template=templates.template("minecraft:"+spec.location);check(template.entityAnchors().isEmpty(),"no live entity template admission");
        var data=Map.<String,Tag>of("PosX",new IntTag(x),"PosY",new IntTag(y),"PosZ",new IntTag(z),
                "rotation",new StringTag(turn==0?"NONE":"CLOCKWISE_90"),"pool_element",element);
        var piece=new StructureStarts.Piece("minecraft:jigsaw",template.bounds(x,y,z,turn,0,0),-1,0,data);
        new StructureTemplatePlacement(templates,facts,region,0,0).place(piece,random,new FeatureRegion.Pos(x,y,z));
    }
    static FreshStockDecoration.Column column(FeatureRegion region,ChunkPos at,String biome){
        var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();var value=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,ChunkProperties.vanilla26_4_1().biomeCount(),
                VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:"+biome)));
        for(var n:FeatureDependencyPlan.window(at,1))quarts.put(n,Collections.nCopies(4,value));
        var c=region.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,42,quarts);var empty=new CompoundTag(Map.of());
        return new FreshStockDecoration.Column(d.terrain(),d.ticks(),new CompoundTag(Map.of("starts",empty,"References",empty)),FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois());
    }
    static ChunkNbtDocument complete(FeatureRegion region,String biome)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        for(var at:FeatureDependencyPlan.window(CENTER,1))all.put(at,column(region,at,biome));
        return FreshStockLighting.finishStorage(CENTER,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
    }
    static List<Saved> ticks(ByteBuffer input){
        var list=new ArrayList<Saved>();int n=input.getInt();for(int i=0;i<n;i++)list.add(new Saved(input.getInt(),new calcite.game.BlockPos(input.getInt(),input.getInt(),input.getInt()),input.getInt(),input.getInt()));return list;
    }
    static List<List<Integer>> marks(ByteBuffer input){
        var out=new ArrayList<List<Integer>>();int n=input.getInt();for(int i=0;i<n;i++){var list=new ArrayList<Integer>();int k=input.getInt();for(int j=0;j<k;j++)list.add(input.getInt());out.add(List.copyOf(list));}return List.copyOf(out);
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path dir=Path.of(path);var facts=FeatureFacts.open(dir.resolve("features.gz"));var defaults=StockStructureTemplates.open(VerifiedVanillaBundle.open(dir.resolve("server-26.4.1.jar")));
        var raw=defaults.withoutNativeProcessorPrograms();var typed=defaults.withNativeProcessorPrograms();
        byte[] fixture;try(var in=new GZIPInputStream(Objects.requireNonNull(NativeStockVillageProcessorFamilyTest.class.getResourceAsStream("native-stock-village-processor-family.bin.gz")))){fixture=in.readAllBytes();}
        var input=ByteBuffer.wrap(fixture).order(ByteOrder.LITTLE_ENDIAN);int states=0,heights=0,bes=0,cold=0,queueRows=0,markRows=0;
        Path root=Files.createTempDirectory("stock-village-processor-family");
        try{
            for(var spec:SPECS){
                String id="minecraft:"+spec.processor;var location=new StringTag("minecraft:"+spec.location);var control=blank(facts,spec.biome);
                var reference=typed.processorProgram(id,facts,control);check(reference!=null,"authored named family program");
                check(defaults.processorProgram(id,facts,control)==null,"no broad promoted list-id gate");
                check(defaults.villageProcessorCandidate(id,location,true,spec.rigid,true,control),"actual authored ordinary village binding");
                check(defaults.villageProcessorProgram(id,location,true,spec.rigid,true,defaults.template(location.value()),facts,control)==reference,
                        "ordinary authored default selects exact measured program");
                check(!defaults.villageProcessorCandidate(id,location,false,spec.rigid,true,control)
                        &&!defaults.villageProcessorCandidate(id,location,true,!spec.rigid,true,control)
                        &&!defaults.villageProcessorCandidate(id,location,true,spec.rigid,false,control),"unproved element/projection/liquid settings unchanged");
                check(!raw.villageProcessorCandidate(id,location,true,spec.rigid,true,control),"explicit raw guard");
                check(!defaults.villageProcessorCandidate(id,new StringTag("minecraft:village/plains/zombie/streets/corner_01"),true,spec.rigid,true,control),"zombie binding refused");
                var held=blank(facts,spec.biome);held.chunk(0,0).imposter=true;
                check(!defaults.villageProcessorCandidate(id,location,true,spec.rigid,true,held),"retained/imposter unchanged");
                for(int turn=0;turn<2;turn++){
                    long seed=turn==0?3:19;var a=blank(facts,spec.biome);var b=blank(facts,spec.biome);var ar=WorldgenRandom.xoroshiro(seed);var br=WorldgenRandom.xoroshiro(seed);
                    check(input.getInt()==1,"positive native actual pool element "+spec.processor);int next=input.getInt();
                    place(raw,facts,a,ar,spec,turn);place(defaults,facts,b,br,spec,turn);
                    check(ar.nextInt()==next&&br.nextInt()==next,"native next RNG "+spec.processor);
                    var central=new int[16384];
                    for(int y=0;y<64;y++)for(int z=-16;z<32;z++)for(int x=-16;x<32;x++){
                        int expected=input.getInt();var pos=new FeatureRegion.Pos(x,y,z);int av=a.state(pos),bv=b.state(pos);
                        if(av!=expected||bv!=expected)throw new AssertionError(spec.processor+" native/state "+turn+" "+pos+" "+expected+"/"+av+"/"+bv);states++;
                        if(x>=0&&x<16&&z>=0&&z<16)central[(y<<8)|(z<<4)|x]=expected;
                    }
                    for(var map:MAPS)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                        int expected=input.getInt();check(a.height(map,x,z)==expected&&b.height(map,x,z)==expected,"native height "+spec.processor);heights++;
                    }
                    var queues=new SavedChunkTicks.Queues(ticks(input),ticks(input));var post=marks(input);
                    queueRows+=queues.blocks().size()+queues.fluids().size();markRows+=post.stream().mapToInt(List::size).sum();
                    byte[] nb=new byte[input.getInt()];input.get(nb);var nativeBes=((ListTag)NbtCodec.readNamed(nb,NbtCodec.DEFAULT_LIMITS).tag()).elements();
                    var ca=column(a,CENTER,spec.biome);var cb=column(b,CENTER,spec.biome);
                    check(ca.ticks().equals(queues)&&cb.ticks().equals(queues),"native tick queues "+spec.processor);
                    check(ca.terrain().postProcessing().equals(post)&&cb.terrain().postProcessing().equals(post),"native post marks "+spec.processor);
                    var full=complete(b,spec.biome);var former=complete(a,spec.biome);
                    check(Arrays.equals(full.bytes(),former.bytes()),"raw/typed exact physical FULL "+spec.processor);
                    check(((ListTag)full.tag().children().get("block_entities")).elements().equals(nativeBes),"native FULL block entities "+spec.processor);bes+=nativeBes.size();
                    Path folder=Files.createDirectory(root.resolve(spec.processor+"-"+turn));
                    try(var file=AnvilRegionFile.open(folder,0,0,true)){full.writeTo(file,AnvilCompression.DEFLATE,1);}
                    try(var file=AnvilRegionFile.openReadOnly(folder,0,0)){
                        var reopened=ChunkNbtDocument.readFrom(file,CENTER).orElseThrow();check(Arrays.equals(full.bytes(),reopened.bytes()),"cold FULL "+spec.processor);
                        var body=SavedChunkFeed.decodeStock(reopened,new SavedChunkFeed.Dimension(0,4,true)).world();
                        for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)check(body.block(x,y,z)==central[(y<<8)|(z<<4)|x],"native cold central full body");
                        check(SavedChunkTicks.WORLDGEN.read(CENTER,reopened.tag()).equals(queues),"native cold ticks");
                    }
                    cold++;
                }
                System.out.println("exact native ordinary village family "+spec.processor);
            }
            check(!input.hasRemaining(),"native family receipt extent");
            var entityRegion=blank(facts,"taiga");var entityTemplate=new StringTag("minecraft:village/taiga/houses/taiga_armorer_2");
            var entityBody=defaults.template(entityTemplate.value());
            check(entityBody.entities()&&defaults.villageProcessorCandidate("minecraft:mossify_10_percent",entityTemplate,true,true,true,entityRegion),"authored entityful negative control");
            check(defaults.villageProcessorProgram("minecraft:mossify_10_percent",entityTemplate,true,true,true,entityBody,facts,entityRegion)==null,
                    "authored entityful template retains old raw default");
            System.out.println("ordinary village typed: "+SPECS.size()+" named lists, "+states+" native blocks, "+heights+" heights, "+bes+" block entities, "+queueRows+" ticks, "+markRows+" marks, "+cold+" physical cold FULLs");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
