package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.file.*;
import java.io.*;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Ordinary Overworld exact late delta with a dry block, pending mark and
 * block tick, as the native late_data source packs the same retained cut.
 * Actual region owner + physical MCA comparison; not a new generation lane. */
public final class OrdinaryLateLightRebaseTest {
    private static final ChunkPos AT=new ChunkPos(-2,3);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension DIM=new SavedChunkFeed.Dimension(-64,24,true);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int GOLD=SurfaceAssets.state("minecraft:gold_block");
    private static void check(boolean b,String m){if(!b)throw new AssertionError(m);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ChunkNbtDocument source(){
        var doc=ChunkNbtDocument.createFull(AT,-4);
        var air=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        int plains=R.biomes().decode(new StringTag("minecraft:plains"));
        var quart=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,R.biomes().size(),plains);
        var full=new RuntimePalette(RuntimePalette.Kind.BIOMES,R.biomes().size(),plains);
        for(int y=-4;y<20;y++)doc=doc.withSection(ChunkSectionNbt.create(y)
                .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),air)
                .withPalette(RuntimePalette.Kind.BIOMES,R.biomes(),full)
                .withPalette(RuntimePalette.Kind.NOISE_BIOMES,R.biomes(),quart));
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("status",new StringTag("minecraft:features"));
        var heights=new LinkedHashMap<String,Tag>();
        for(var kind:WorldChunk.Heightmap.values())heights.put(kind.name(),new LongArrayTag(new BitStorage(9,256).words()));
        fields.put("Heightmaps",new CompoundTag(heights));
        return doc.withTag(new CompoundTag(fields));
    }
    private static byte[] layer(int salt){var b=new byte[2048];for(int i=0;i<b.length;i++)b[i]=(byte)(i*19+salt);return b;}
    private static ChunkNbtDocument newest(ChunkNbtDocument before){
        var fields=new LinkedHashMap<>(before.tag().children());fields.put("status",new StringTag("minecraft:initialize_light"));
        fields.put("LastUpdate",new LongTag(77));fields.put("InhabitedTime",new LongTag(5));
        var saved=before.withTag(new CompoundTag(fields));
        for(var entry:Map.of(-5,"BlockLight",0,"BlockLight",3,"SkyLight",20,"SkyLight").entrySet()){
            var section=saved.section(entry.getKey()).orElseGet(()->ChunkSectionNbt.create(entry.getKey()));
            var row=new LinkedHashMap<>(section.tag().children());row.put(entry.getValue(),new ByteArrayTag(layer(entry.getKey())));
            saved=saved.withSection(new ChunkSectionNbt(new CompoundTag(row)));
        }
        fields=new LinkedHashMap<>(saved.tag().children());fields.put("sections",new ListTag(10,
                saved.sections().stream().sorted(Comparator.comparingInt(ChunkSectionNbt::y)).map(s->(Tag)s.tag()).toList()));
        return saved.withTag(new CompoundTag(fields));
    }
    private static void save(Path root,ChunkNbtDocument doc)throws IOException{
        try(var file=AnvilRegionFile.open(root,AT.regionX(),AT.regionZ(),true)){doc.writeTo(file,AnvilCompression.DEFLATE,77);}
    }
    private static ChunkNbtDocument read(Path root)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(root,AT.regionX(),AT.regionZ())){return ChunkNbtDocument.readFrom(file,AT).orElseThrow();}
    }
    private static void compare(ChunkNbtDocument actual,ChunkNbtDocument nativeDoc){
        for(String key:List.of("status","LastUpdate","InhabitedTime","Heightmaps","structures"))
            eq(nativeDoc.tag().children().get(key),actual.tag().children().get(key));
        eq(SavedChunkTicks.WORLDGEN.read(AT,nativeDoc.tag()),SavedChunkTicks.WORLDGEN.read(AT,actual.tag()));
        eq(SavedPostProcessing.offsets(nativeDoc,-64,24),SavedPostProcessing.offsets(actual,-64,24));
        for(int y=-5;y<=20;y++){
            var a=actual.section(y).orElseThrow();var b=nativeDoc.section(y).orElseThrow();
            for(String key:List.of("BlockLight","SkyLight"))eq(b.tag().children().get(key),a.tag().children().get(key));
            if(y< -4||y>=20)continue;
            for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
                var reg=kind==RuntimePalette.Kind.BLOCK_STATES?R.blockStates():R.biomes();
                var left=a.palette(kind,reg).orElseThrow();var right=b.palette(kind,reg).orElseThrow();
                for(int i=0;i<4096;i++)eq(right.get(i),left.get(i));
            }
        }
    }
    public static void main(String[] args)throws Exception{
        String path=System.getenv("CALCITE_TEST_FEATURE_FACTS");
        if(path==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_FEATURE_FACTS");return;}
        var root=Files.createTempDirectory("ordinary-late-light-cut");
        try{
            save(root,source());var before=read(root);check(LegacyProtoCompletion.lateWritable(before,DIM),"original ordinary gate");
            var facts=FeatureFacts.open(Path.of(path));var chunks=new ArrayList<FeatureRegion.Chunk>();
            for(int i=0;i<9;i++)chunks.add(new FeatureRegion.Chunk(SavedTerrainColumns.terrain(before,LEVEL)));
            var center=chunks.get(4);center.restoreSaved(before,false);
            var region=new FeatureRegion(AT.x(),AT.z(),facts,chunks,42,null,null,63,384);
            var pos=new FeatureRegion.Pos((AT.x()<<4)+6,60,(AT.z()<<4)+7);
            check(region.set(pos,GOLD,2),"ordinary dry owner edit");
            region.mark(pos);region.schedule(false,R.blockType(GOLD),pos,1);
            var delta=LateProtoDecoration.merge(before,center).orElseThrow();
            check(LegacyProtoCompletion.lateWritable(delta.after(),DIM),"existing ordinary late gate");
            save(root,newest(before));var latest=read(root);
            check(!LegacyProtoCompletion.lateWritable(latest,DIM),"lighted partial unexpectedly admitted as generation source");
            var merged=LateProtoDecoration.overNewest(delta,latest,DIM).orElseThrow();
            // Existing generation input, stage and unknown source changes
            // are not authorized just because the latest light is valid.
            var altered=latest.withSection(latest.section(7).orElseThrow().withPalette(RuntimePalette.Kind.BLOCK_STATES,
                    R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),GOLD)));
            check(LateProtoDecoration.overNewest(delta,altered,DIM).isEmpty(),"changed physical terrain admitted");
            var changedFields=new LinkedHashMap<>(latest.tag().children());changedFields.put("status",new StringTag("minecraft:full"));
            check(LateProtoDecoration.overNewest(delta,latest.withTag(new CompoundTag(changedFields)),DIM).isEmpty(),"FULL admitted");
            changedFields=new LinkedHashMap<>(latest.tag().children());changedFields.put("foreign_source",new IntTag(1));
            check(LateProtoDecoration.overNewest(delta,latest.withTag(new CompoundTag(changedFields)),DIM).isEmpty(),"changed foreign source admitted");
            eq(SavedChunkTicks.WORLDGEN.read(AT,delta.after().tag()),SavedChunkTicks.WORLDGEN.read(AT,merged.tag()));
            eq(SavedPostProcessing.offsets(delta.after(),-64,24),SavedPostProcessing.offsets(merged,-64,24));
            for(int y=-5;y<=20;y++)for(String key:List.of("BlockLight","SkyLight"))
                eq(latest.section(y).orElseThrow().tag().children().get(key),merged.section(y).orElseThrow().tag().children().get(key));
            save(root,merged);var cold=read(root);check(Arrays.equals(merged.bytes(),cold.bytes()),"cold source bytes");
            if(args.length==1){
                var capture=Path.of(args[0]);Files.createDirectories(capture);
                Files.write(capture.resolve("ordinary-late-after.nbt"),delta.after().bytes());
                Files.write(capture.resolve("ordinary-late-newest.nbt"),latest.bytes());
                Files.write(capture.resolve("ordinary-late-physical.nbt"),cold.bytes());
            }else if(args.length==2)compare(ChunkNbtDocument.read(Files.readAllBytes(Path.of(args[0]))),
                    ChunkNbtDocument.read(Files.readAllBytes(Path.of(args[1]))));
            else try(var in=new GZIPInputStream(Objects.requireNonNull(OrdinaryLateLightRebaseTest.class.getResourceAsStream("ordinary-late-light-overworld-native.nbt.gz")))){
                compare(cold,ChunkNbtDocument.read(in.readAllBytes()));
            }
            System.out.println("ordinary late sky/block light cut: exact existing dry region delta with pending mark/tick, physical cold payload, changed source refused");
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
