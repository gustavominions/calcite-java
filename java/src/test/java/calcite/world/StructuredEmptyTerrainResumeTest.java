package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.*;

public final class StructuredEmptyTerrainResumeTest {
    private static final String END="minecraft:the_end";
    private static final ChunkPos CENTER=new ChunkPos(0,0);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,256);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());

    private static void settings(Path path)throws Exception {
        Named named;
        try(var in=new GZIPInputStream(Files.newInputStream(path))){named=NbtCodec.readNamed(in.readAllBytes(),NbtCodec.DEFAULT_LIMITS);}
        var root=new LinkedHashMap<>(((CompoundTag)named.tag()).children());
        var data=new LinkedHashMap<>(((CompoundTag)root.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)data.get("dimensions")).children());
        var stem=new LinkedHashMap<>(((CompoundTag)dims.get(END)).children());
        stem.put("generator",new CompoundTag(Map.of("type",new StringTag("minecraft:noise"),"settings",new StringTag("minecraft:end"),
                "biome_source",new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:the_void"))))));
        dims.put(END,new CompoundTag(stem));data.put("dimensions",new CompoundTag(dims));data.put("generate_structures",new ByteTag((byte)1));
        root.put("data",new CompoundTag(data));
        try(var out=new GZIPOutputStream(Files.newOutputStream(path))){out.write(NbtCodec.writeNamed(new Named(named.name(),new CompoundTag(root))));}
    }
    private static ChunkNbtDocument column(ChunkPos at,boolean terrain){
        var doc=ChunkNbtDocument.createFull(at,0);
        var f=new LinkedHashMap<>(doc.tag().children());
        f.put("status",new StringTag(terrain?"minecraft:terrain":"minecraft:full"));
        f.put("isLightOn",new ByteTag((byte)(terrain?0:1)));
        f.put("structures",new CompoundTag(Map.of("starts",EMPTY,"References",EMPTY)));
        f.put("fixture_marker",new IntTag(730));
        var reg=VanillaWorldRegistries.v26_4_1();int biome=reg.biomes().decode(new StringTag("minecraft:the_void"));
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes().size(),biome);
        var blocksBiome=new RuntimePalette(RuntimePalette.Kind.BIOMES,reg.biomes().size(),biome);
        var sections=new ArrayList<Tag>();
        for(int y=0;y<16;y++){
            var section=ChunkSectionNbt.create(y);
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
            if(terrain&&y==5)blocks.set(8,0,8,SurfaceAssets.state("minecraft:stone"));
            section=section.withPalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates(),blocks)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,reg.biomes(),quart);
            if(!terrain)section=section.withPalette(RuntimePalette.Kind.BIOMES,reg.biomes(),blocksBiome);
            sections.add(section.tag());
        }
        f.put("sections",new ListTag(10,sections));
        return doc.withTag(new CompoundTag(f));
    }
    private static byte[] read(Path folder,ChunkPos at)throws Exception {
        try(var file=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return file.read(at).orElseThrow();}
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws Exception {
        var p=doc.position();try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){
            doc.writeTo(file,AnvilCompression.DEFLATE,0);
        }
    }
    private static Map<ChunkPos,FreshStockDecoration.Column> finish(StockWorldGeneration.Cohort co){
        while(co.advance()){}
        return co.take().orElseThrow();
    }
    public static void main(String[] args)throws Exception {
        var surfaces=SurfaceAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SURFACE_ASSETS"))));
        var carvers=CarverAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_CARVER_ASSETS"))));
        var facts=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS")));
        var archive=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_JIGSAW_BUNDLE")));
        var assets=new StockWorldGeneration.Structures(
                StructureAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_STRUCTURE_ASSETS")))),
                JigsawPools.openStock(archive),StockStructureTemplates.open(archive));
        Path root=Files.createTempDirectory("empty-structure-terrain");
        try{
            SavedWorldStartTest.setUp(root);
            settings(root.resolve("data/minecraft/world_gen_settings.dat"));
            Path folder=root.resolve("dimensions/minecraft/the_end/region");
            var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
            var previous=new HashMap<ChunkPos,ByteBuffer>();
            for(var p:required){var doc=column(p,p.equals(CENTER));write(folder,doc);previous.put(p,ByteBuffer.wrap(doc.bytes()));}
            try(var owner=SavedWorldStart.open(root)){
                var bounds=owner.realms().stream().filter(r->r.name().equals(END)).findFirst().orElseThrow().bounds();
                var generator=owner.stockGeneration(END,surfaces,carvers,facts,assets);
                var storage=owner.openStockChunkStorage(END,generator.settings(),TICKS,FreshStockLighting::project);
                assert storage.borderProbe().orElseThrow().inspect(CENTER) instanceof TicketedStockChunks.TerrainInput : "structure flag hid a resumable empty terrain";
                try {
                    storage.readForTicket(CENTER,new AtomicBoolean(true),p->{throw new AssertionError("foreign generator called");},null);
                    throw new AssertionError("foreign structured generator admitted");
                }catch(java.io.IOException refusal){assert refusal.getMessage().contains("requires its stock generation owner");}
                var neighbors=storage.neighbors(CENTER);
                // A saved dependency with real structure metadata still requires the unimplemented handoff.
                var withStructure=new ArrayList<>(neighbors);
                int index=0;while(withStructure.get(index).position().equals(CENTER))index++;
                var other=withStructure.get(index);var altered=new LinkedHashMap<>(other.tag().children());
                altered.put("structures",new CompoundTag(Map.of("starts",EMPTY,"References",new CompoundTag(
                        Map.of("minecraft:end_city",new LongArrayTag(new long[]{CENTER.pack()}))))));
                withStructure.set(index,other.withTag(new CompoundTag(altered)));
                try{generator.resume(CENTER,withStructure);throw new AssertionError("nonempty structure metadata admitted");}
                catch(UnsupportedOperationException refused){}
                assert previous.get(CENTER).equals(ByteBuffer.wrap(read(folder,CENTER)));
                // Independent same-seed, structure-disabled branch gives the exact expected completed body.
                var settings=new LinkedHashMap<>(generator.settings().children());
                settings.put("generate_structures",new ByteTag((byte)0));
                var disabled=StockWorldGeneration.open(new CompoundTag(settings),END,surfaces,carvers,facts,assets,bounds);
                var expectedCols=finish(disabled.resume(CENTER,neighbors));
                var reference=LegacyProtoCompletion.merge(column(CENTER,true),
                        FreshStockLighting.finish(CENTER,expectedCols,bounds.hasSky(),TICKS,0L),bounds);
                var input=storage.readForTicket(CENTER,new AtomicBoolean(true),generator,null);
                assert input instanceof TicketedStockChunks.SavedRead.Resume;
                var resume=(TicketedStockChunks.SavedRead.Resume)input;
                var columns=finish(resume.cohort());
                var completed=resume.finish().save(columns).orElseThrow().document();
                assert Arrays.equals(reference.bytes(),completed.bytes()):"structure flag changed no-starts resume bytes";
                assert completed.status().orElseThrow().equals("minecraft:full");
                assert completed.tag().children().get("fixture_marker").equals(new IntTag(730));
                var world=SavedChunkFeed.decodeStock(completed,bounds).world();
                assert world.block(8,80,8)==SurfaceAssets.state("minecraft:stone");
                assert world.block(8,3,8)==SurfaceAssets.state("minecraft:cobblestone"):"void decoration did not run";
                assert Arrays.equals(completed.bytes(),read(folder,CENTER));
                for(var p:required)if(!p.equals(CENTER))assert previous.get(p).equals(ByteBuffer.wrap(read(folder,p))):p;
                System.out.println("StructuredEmptyTerrainResumeTest: "+required.size()+" physical inputs, same FULL bytes "+completed.bytes().length+", all neighboring slots unchanged");
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
