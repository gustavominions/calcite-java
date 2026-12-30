package calcite.world;

import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;

/** Seven whole official template-authored static block entity source families. */
public final class StockAuthoredStaticRowsTest {
    private static final Set<String> TYPES=Set.of("minecraft:sign","minecraft:lectern","minecraft:comparator",
            "minecraft:mob_spawner","minecraft:campfire","minecraft:copper_golem_statue","minecraft:creaking_heart");
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(0,64);
    private static final int STONE=SurfaceAssets.state("minecraft:stone"),BARRIER=SurfaceAssets.state("minecraft:barrier");
    private static final ChunkPos CENTER=new ChunkPos(-19,-11);
    private static final String PREFIX="data/minecraft/structure/";
    private record Source(String name,int palette,StockStructureTemplates.Block row,String kind) {}
    private static void check(boolean value,String label){if(!value)throw new AssertionError(label);}
    private static void word(ByteArrayOutputStream out,int n){out.write(n);out.write(n>>>8);out.write(n>>>16);out.write(n>>>24);}
    private static String hash(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var fields=new TreeMap<String,Tag>();
            c.children().forEach((k,v)->fields.put(k,canonical(v)));
            return new CompoundTag(fields);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(StockAuthoredStaticRowsTest::canonical).toList());
        return tag;
    }
    private static ListTag list(List<? extends Tag> rows){return new ListTag(rows.isEmpty()?0:10,new ArrayList<Tag>(rows));}
    private static byte[] next(ByteBuffer nativeBytes){
        byte[] bytes=new byte[nativeBytes.getInt()];nativeBytes.get(bytes);return bytes;
    }
    private static void emit(ByteArrayOutputStream out,Tag tag)throws Exception{
        byte[] bytes=NbtCodec.writeNetwork(tag);word(out,bytes.length);out.write(bytes);
    }
    private static FeatureRegion blank(FeatureFacts facts){
        int[] states=new int[16384],heights=new int[256];Arrays.fill(states,STONE);Arrays.fill(heights,64);
        var fill=new NoiseTerrain.Chunk(LEVEL,states,heights,heights,Collections.nCopies(4,List.<Integer>of()));
        var chunks=IntStream.range(0,9).mapToObj(i->new FeatureRegion.Chunk(fill)).toList();
        return FeatureRegion.withRetainedBiomes(CENTER.x(),CENTER.z(),facts,chunks,1,(x,y,z)->"minecraft:plains",null,63,64,false);
    }
    private static byte[] cold(FeatureRegion r)throws Exception{
        var all=new HashMap<ChunkPos,FreshStockDecoration.Column>();
        var biome=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,ChunkProperties.vanilla26_4_1().biomeCount(),
                VanillaWorldRegistries.v26_4_1().biomes().decode(new StringTag("minecraft:plains")));
        var empty=new CompoundTag(Map.of());
        var structures=new java.util.LinkedHashMap<String,Tag>();
        structures.put("References",empty);structures.put("starts",empty);
        for(var at:FeatureDependencyPlan.window(CENTER,1)){
            var quarts=new HashMap<ChunkPos,List<RuntimePalette>>();
            for(var neighbor:FeatureDependencyPlan.window(at,1))quarts.put(neighbor,Collections.nCopies(4,biome));
            var c=r.chunk(at.x()<<4,at.z()<<4);var d=FeatureRegion.handoffPrepared(at,c,1,quarts);
            all.put(at,new FreshStockDecoration.Column(d.terrain(),d.ticks(),new CompoundTag(structures),
                    FeatureRegion.blockEntityTags(c),FeatureRegion.entityTags(at,c),c.savedPois()));
        }
        var saved=FreshStockLighting.finishStorage(CENTER,all,true,SavedChunkTicks.WORLDGEN,0,GeneratedBlockRegistry.stock()).document();
        var tmp=Files.createTempDirectory("stock-authored-static");
        try{
            byte[] bytes=saved.bytes();
            try(var mca=AnvilRegionFile.open(tmp,CENTER.regionX(),CENTER.regionZ(),false)){saved.writeTo(mca,AnvilCompression.DEFLATE,123);}
            try(var mca=AnvilRegionFile.open(tmp,CENTER.regionX(),CENTER.regionZ(),false)){
                byte[] from=mca.read(CENTER).orElseThrow();check(Arrays.equals(bytes,from),"cold authored FULL bytes");
                var doc=ChunkNbtDocument.read(from);
                check(doc.tag().children().get("block_entities").equals(list(all.get(CENTER).blockEntities())),"cold authored real rows");
                check(SavedChunkTicks.WORLDGEN.read(CENTER,doc.tag()).equals(all.get(CENTER).ticks()),"cold native queue rows");
                var loaded=SavedChunkFeed.decodeStock(doc,new SavedChunkFeed.Dimension(0,4,true));
                var actual=r.chunk(CENTER.x()<<4,CENTER.z()<<4);
                for(int y=0;y<64;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
                    check(loaded.world().block(x,y,z)==actual.blocks[y*256+z*16+x],"cold exact source block state");
            }
            return bytes;
        }finally{
            try(var paths=Files.walk(tmp)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(path);}
        }
    }
    public static void main(String[] args)throws Exception{
        String ff=System.getenv("CALCITE_TEST_FEATURE_FACTS"),bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(ff==null||bundle==null)StandaloneSkip.missing("stock feature facts and verified server bundle");
        var facts=FeatureFacts.open(Path.of(ff));var verified=VerifiedVanillaBundle.open(Path.of(bundle));
        var templates=StockStructureTemplates.open(verified);
        int count=0,excluded=0;
        var source=new ArrayList<Source>();var tally=new TreeMap<String,Integer>();
        // Independent complete official archive scan, decode every candidate
        // through actual stock template catalog with bounded worker ownership.
        try(var zip=verified.worldEntries()){
            for(var entry=zip.getNextEntry();entry!=null;entry=zip.getNextEntry()){
                String path=entry.getName();
                if(!path.startsWith(PREFIX)||!path.endsWith(".nbt"))continue;
                count++;
                String raw;
                try(var gz=new GZIPInputStream(new ByteArrayInputStream(zip.readAllBytes()))){
                    raw=new String(gz.readAllBytes(),StandardCharsets.ISO_8859_1);
                }
                if(TYPES.stream().noneMatch(raw::contains))continue;
                String name="minecraft:"+path.substring(PREFIX.length(),path.length()-4);
                var t=templates.detachedWorker().template(name);
                for(int palette=0;palette<t.palettes().size();palette++)for(var row:t.placementPalette(palette,facts)){
                    if(row.data()==null||!(row.data().children().get("id") instanceof StringTag id)||!TYPES.contains(id.value()))continue;
                    String kind=StockTemplateBlockEntities.typeForStockBlock(FeatureFacts.blockId(row.state()));
                    if(!id.value().equals(kind)){excluded++;continue;}
                    source.add(new Source(name,palette,row,kind));tally.merge(kind,1,Integer::sum);
                }
            }
        }
        source.sort(java.util.Comparator.comparing(Source::name).thenComparingInt(Source::palette));
        // One outside-shape row per family must retain the pre-existing raw
        // lane, never broaden this native typed authored source admission.
        for(String kind:TYPES){
            var first=source.stream().filter(row->row.kind().equals(kind)).findFirst().orElseThrow();
            var foreign=new HashMap<>(first.row().data().children());
            switch(kind){
                case "minecraft:campfire" -> foreign.put("CookingTimes",new IntArrayTag(new int[]{1,0,0,0}));
                case "minecraft:lectern" -> foreign.put("Book",new CompoundTag(Map.of()));
                case "minecraft:comparator" -> foreign.put("OutputSignal",new IntTag(15));
                case "minecraft:mob_spawner" -> foreign.put("SpawnData",new CompoundTag(Map.of("entity",new CompoundTag(Map.of("id",new StringTag("minecraft:pig"))))));
                case "minecraft:sign" -> foreign.put("front_text",new CompoundTag(Map.of("messages",new ListTag(10,
                        Collections.nCopies(4,new CompoundTag(Map.of("text",new StringTag("other"),"bold",new ByteTag((byte)1))))))));
                case "minecraft:copper_golem_statue" -> foreign.put("components",new CompoundTag(Map.of("minecraft:custom_name",new StringTag("other"))));
                case "minecraft:creaking_heart" -> foreign.put("creaking",new IntArrayTag(new int[]{1,2,3,4}));
                default -> throw new AssertionError(kind);
            }
            check(!BlockEntitySaveOracle.authoredStaticStock(kind.substring(10),foreign)
                    &&BlockEntitySaveOracle.loadTemplateFields(kind,foreign)==foreign,"outside authored source raw lane "+kind);
        }
        var manifest=new ArrayList<Tag>();var r=blank(facts);var placer=WorldgenRandom.xoroshiro(27);
        for(int i=0;i<source.size();i++){
            var s=source.get(i);var row=s.row();
            manifest.add(new CompoundTag(Map.of("template",new StringTag(s.name()),"palette",new IntTag(s.palette()),
                    "pos",new IntArrayTag(new int[]{row.x(),row.y(),row.z()}),"state",new IntTag(row.state()),
                    "block",new StringTag(FeatureFacts.block(row.state())),"type",new StringTag(s.kind()),"authored",row.data())));
            int x=(CENTER.x()<<4)+(i%8)*2+1,z=(CENTER.z()<<4)+((i/8)%8)*2+1,y=8+(i/64)*4;
            var at=new FeatureRegion.Pos(x,y,z);
            r.set(at,BARRIER,820);
            check(r.set(at,row.state(),18),"source block write");
            r.templateEntity(at,row.state(),row.data(),placer);
        }
        var chunk=r.chunk(CENTER.x()<<4,CENTER.z()<<4);
        var part=list(FeatureRegion.partWayBlockEntityTags(chunk));
        var full=list(FeatureRegion.blockEntityTags(chunk));
        var raw=new ByteArrayOutputStream();int next=placer.nextInt();
        word(raw,count);word(raw,excluded);word(raw,0);word(raw,next);
        var claim=canonical(list(manifest));
        emit(raw,claim);emit(raw,part);emit(raw,full);
        for(int state:chunk.blocks)word(raw,state);
        if(args.length==1){
            var ref=ByteBuffer.wrap(Files.readAllBytes(Path.of(args[0]))).order(ByteOrder.LITTLE_ENDIAN);
            check(ref.getInt()==count&&ref.getInt()==excluded,"native official scan count");
            check(ref.getInt()==0,"native authored source decode errors");
            check(ref.getInt()==next,"native placement RNG");
            check(canonical(NbtCodec.readNetwork(next(ref))).equals(claim),"native complete authored manifest");
            check(Arrays.equals(next(ref),NbtCodec.writeNetwork(part)),"native raw partway rows");
            check(Arrays.equals(next(ref),NbtCodec.writeNetwork(full)),"native raw FULL rows");
            for(int state:chunk.blocks)check(ref.getInt()==state,"native held actual stock source state");
            check(!ref.hasRemaining(),"native trailing bytes");
        }
        check(count==1511&&excluded==0&&source.size()==175&&part.elements().size()==175&&full.elements().size()==175
                &&tally.equals(Map.of("minecraft:campfire",128,"minecraft:comparator",19,"minecraft:copper_golem_statue",9,
                "minecraft:creaking_heart",1,"minecraft:lectern",11,"minecraft:mob_spawner",2,"minecraft:sign",5)),
                "whole physical authored source family counts");
        check(raw.size()==169817&&hash(raw.toByteArray()).equals(
                "32446dfb5dd43dff29c01146bace13ffe54a19badc80f21ad1e01ef544d2dde7"),"pinned canonical manifest and raw native rows");
        byte[] cold=cold(r);
        check(cold.length==40650&&hash(cold).equals(
                "09d34943a3d07107332aaf1c80e35247cd4efdd3b69b9939b191c76cfaccd7ac"),"pinned physical FULL bytes");
        System.out.printf("%d templates, %d actual authored rows %s, %d excluded; %d transcript bytes %s; FULL cold %d bytes %s%n",
                count,source.size(),tally,excluded,raw.size(),hash(raw.toByteArray()),cold.length,hash(cold));
    }
}
