package calcite.world;

import calcite.ServerMain;
import calcite.game.ScheduledBlockTicks.Saved;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.SavedMapRenderer.Area;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;

/** Native-style checker contracts, physical stock worker runs and independent
 * sealed full-generation source witness, before scratch ownership is retired. */
public final class StockGeneratorCheckerTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static void bad(Runnable r){
        try{r.run();throw new AssertionError("invalid request accepted");}catch(IllegalArgumentException expected){}
    }
    private static final ChunkPos P=new ChunkPos(-3,2);
    private static final List<ChunkPos> SHIP=List.of(new ChunkPos(-46,28),new ChunkPos(-46,29));
    private static final String WORLD="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static StringTag id(String name){return new StringTag("minecraft:"+name);}
    private static void planning(){
        check(StockGeneratorChecker.runs(List.of(1,4,8)).equals(List.of(new StockGeneratorChecker.Run(1,false),
                new StockGeneratorChecker.Run(4,false),new StockGeneratorChecker.Run(8,false),new StockGeneratorChecker.Run(8,true))),"native run order");
        check(StockGeneratorChecker.runs(List.of(256)).size()==2,"native maximum width");
        check(StockGeneratorChecker.plan(new Area(-16,-16,16,16)).equals(List.of(
                new ChunkPos(-1,-1),new ChunkPos(0,-1),new ChunkPos(1,-1),new ChunkPos(-1,0),new ChunkPos(0,0),
                new ChunkPos(1,0),new ChunkPos(-1,1),new ChunkPos(0,1),new ChunkPos(1,1))),"native z then x order");
        bad(()->StockGeneratorChecker.plan(new Area(0,0,8192,8191)));
        bad(()->StockGeneratorChecker.runs(List.of(0)));
        bad(()->StockGeneratorChecker.runs(List.of(257)));
        bad(()->StockGeneratorChecker.runs(Collections.nCopies(9,1)));
        bad(()->StockGeneratorChecker.runs(List.of()));
        for(String[] args:new String[][]{{"--check-generator","plugin"},{"--check-generator","vanilla"},
                {"--check-generator","vanilla","--assets","not-opened","--workers","0"},
                {"--check-generator","vanilla","--assets","not-opened","--workers","1,2,3,4,5,6,7,8,9"},
                {"--check-generator","vanilla","--assets","not-opened","--workers","1,257"},
                {"--check-generator","vanilla","--assets","not-opened","--dimension","moon"},
                {"--check-generator","vanilla","--assets","not-opened","--area","0,0,8192,8191"},
                {"--check-generator","vanilla","--assets","not-opened","--structures"}})
            check(ServerMain.run(args)!=0,"invalid generator-check CLI");
    }
    private static ChunkSectionNbt section(int y,boolean swapped,boolean changedBlock,boolean changedBiome){
        Tag stone=id("stone"),dirt=id("dirt");var entries=swapped?List.of(dirt,stone):List.of(stone,dirt);
        var data=new BitStorage(4,4096);
        for(int i=0;i<4096;i++)data.set(i,(i%2)^(swapped?1:0));
        if(changedBlock)data.set((3<<8)|(6<<4)|5,swapped?1:0);
        var blocks=new CompoundTag(Map.of("palette",new ListTag(8,new ArrayList<Tag>(entries)),"data",new LongArrayTag(data.words())));
        var biomes=new CompoundTag(Map.of("palette",new ListTag(8,List.of(id(changedBiome?"desert":"plains")))));
        return new ChunkSectionNbt(new CompoundTag(Map.of("Y",new ByteTag((byte)y),"block_states",blocks,"biomes",biomes)));
    }
    private static ChunkNbtDocument doc(List<ChunkSectionNbt> sections,Map<String,Tag> extras){
        var b=ChunkNbtDocument.createFull(P,-4);var fields=new LinkedHashMap<>(b.tag().children());
        fields.put("sections",new ListTag(10,sections.stream().map(s->(Tag)s.tag()).toList()));fields.putAll(extras);
        return b.withTag(new CompoundTag(fields));
    }
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,value);return doc.withTag(new CompoundTag(fields));
    }
    private static void differences(Path nativeFixtures)throws IOException{
        var a=doc(List.of(section(-4,false,false,false),section(-3,false,false,false)),Map.of());
        var b=doc(List.of(section(-3,true,false,false),section(-4,true,false,false)),Map.of());
        var reversed=new LinkedHashMap<String,Tag>();
        for(var key:b.tag().children().keySet().stream().sorted(Comparator.reverseOrder()).toList())
            reversed.put(key,b.tag().children().get(key));
        b=b.withTag(new CompoundTag(reversed));
        check(!Arrays.equals(a.bytes(),b.bytes())&&GeneratorChunkDifference.difference(a,b).isEmpty(),"palette and compound/section layout ignored");
        var block=doc(List.of(section(-3,true,true,true),section(-4,true,true,false)),Map.of());
        var blockDiff=GeneratorChunkDifference.difference(a,block).orElseThrow();
        check(blockDiff.kind()==GeneratorChunkDifference.Kind.BLOCK&&blockDiff.at().equals(new BlockPos(-43,-61,38))
                &&blockDiff.before().equals("minecraft:dirt")&&blockDiff.after().equals("minecraft:stone"),"first block before any biome");
        var biome=doc(List.of(section(-4,true,false,true),section(-3,true,false,true)),Map.of());
        var biomeDiff=GeneratorChunkDifference.difference(a,biome).orElseThrow();
        check(biomeDiff.kind()==GeneratorChunkDifference.Kind.BIOME&&biomeDiff.at().equals(new BlockPos(-48,-64,32))
                &&biomeDiff.before().equals("minecraft:plains")&&biomeDiff.after().equals("minecraft:desert"),"first biome");
        var lit=section(-4,true,false,false).withLight(true,new NibbleLayer(15));
        var meta=doc(List.of(lit,section(-3,true,false,false)),Map.of("LastUpdate",new LongTag(5),"structures",
                new CompoundTag(Map.of("starts",new CompoundTag(Map.of("minecraft:shipwreck",new IntTag(1)))))));
        var parts=GeneratorChunkDifference.difference(a,meta).orElseThrow();
        check(parts.kind()==GeneratorChunkDifference.Kind.PARTS&&parts.parts().equals(List.of("LastUpdate","sections","structures")),"sorted NBT parts and lighting");
        var orderedA=with(a,"block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("x",new IntTag(1))),
                new CompoundTag(Map.of("x",new IntTag(2))))));
        var orderedB=with(a,"block_entities",new ListTag(10,List.of(new CompoundTag(Map.of("x",new IntTag(2))),
                new CompoundTag(Map.of("x",new IntTag(1))))));
        check(GeneratorChunkDifference.difference(orderedA,orderedB).orElseThrow().parts().equals(List.of("block_entities")),"ordered BE list");
        var owner=new IntArrayTag(new int[]{1,2,3,4});
        var one=entity(1,2,owner);var two=entity(3,4,owner);
        check(GeneratorChunkDifference.entities(List.of(one),List.of(two)),"strip entity/passenger UUIDs");
        check(!GeneratorChunkDifference.entities(List.of(one),List.of(entity(3,4,new IntArrayTag(new int[]{5,6,7,8})))),"owner UUID retained");
        check(!GeneratorChunkDifference.entities(List.of(one,two),List.of(one)),"entity list count retained");
        var otherOwner=entity(5,6,new IntArrayTag(new int[]{5,6,7,8}));
        check(!GeneratorChunkDifference.entities(List.of(one,otherOwner),List.of(otherOwner,one)),"entity list order retained");
        if(nativeFixtures!=null){
            Files.createDirectories(nativeFixtures);
            var fixtures=Map.of("base",a,"layout",b,"block",block,"biome",biome,"parts",meta,"ordered-a",orderedA,"ordered-b",orderedB);
            for(var e:fixtures.entrySet())Files.write(nativeFixtures.resolve(e.getKey()+".nbt"),e.getValue().bytes());
        }
        System.out.println("semantic palette layout, first block/biome, sorted full NBT part and ordered entity comparisons");
    }
    private static ChunkSectionNbt literalSection(int y,Tag before,Tag after,int changedAt,boolean biome){
        int bits=biome?1:4;var indices=new BitStorage(bits,4096);indices.set(changedAt,1);
        // Use logical mixed-list encoding, just as real saved palettes may.
        var container=new CompoundTag(Map.of("palette",ChunkSidecarNbt.mixedList(List.of(before,after)),
                "data",new LongArrayTag(indices.words())));
        return new ChunkSectionNbt(new CompoundTag(Map.of("Y",new ByteTag((byte)y),biome?"biomes":"block_states",container)));
    }
    private static void rawPaletteDifference()throws IOException{
        var stone=id("stone");
        var raw1=new CompoundTag(Map.of("id",stone,"properties",new CompoundTag(Map.of("literal",new StringTag("a")))));
        var raw2=new CompoundTag(Map.of("properties",new CompoundTag(Map.of("literal",new StringTag("b"))),"id",stone));
        // Both are detached literal labels, not a request to register or load
        // a new state. The real native checker compares their SNBT as saved.
        int at=(7<<8)|(9<<4)|11;
        var a=doc(List.of(literalSection(-4,stone,raw1,at,false)),Map.of());
        var b=doc(List.of(literalSection(-4,stone,raw2,at,false)),Map.of());
        var d=GeneratorChunkDifference.difference(a,b).orElseThrow();
        check(d.kind()==GeneratorChunkDifference.Kind.BLOCK&&d.at().equals(new BlockPos(P.x()*16+11,-57,P.z()*16+9))
                &&d.before().equals("{id:\"minecraft:stone\",properties:{literal:\"a\"}}")
                &&d.after().equals("{id:\"minecraft:stone\",properties:{literal:\"b\"}}"),"native detached literal label diagnostic "+d);
        // The native literal case also ignores compound field order.
        var reordered=new LinkedHashMap<String,Tag>();reordered.put("properties",raw1.children().get("properties"));reordered.put("id",stone);
        var same=doc(List.of(literalSection(-4,stone,new CompoundTag(reordered),at,false)),Map.of());
        check(GeneratorChunkDifference.difference(a,same).isEmpty(),"compound ordering leaked into raw palette equality");
        // Keep full current biome coverage: this cell is above the first 64
        // cells and would be missed by the legacy quart-only view.
        var plains=id("plains");int high=(14<<8)|(12<<4)|15;
        var biomeA=doc(List.of(literalSection(-4,plains,id("desert"),high,true)),Map.of());
        var biomeB=doc(List.of(literalSection(-4,plains,id("forest"),high,true)),Map.of());
        var biome=GeneratorChunkDifference.difference(biomeA,biomeB).orElseThrow();
        check(biome.kind()==GeneratorChunkDifference.Kind.BIOME&&biome.at().equals(new BlockPos(P.x()*16+15,-50,P.z()*16+12)),
                "full modern biome first difference");
        // Actual physical scratch comparer, same position and native scan order.
        var root=Files.createTempDirectory("raw-checker-palettes");
        try{
            var first=Files.createDirectory(root.resolve("first"));var second=Files.createDirectory(root.resolve("second"));
            try(var file=AnvilRegionFile.open(first,P.regionX(),P.regionZ(),true)){a.writeTo(file,AnvilCompression.DEFLATE,0);}
            try(var file=AnvilRegionFile.open(second,P.regionX(),P.regionZ(),true)){b.writeTo(file,AnvilCompression.DEFLATE,0);}
            var old=new StockGeneratorChecker.SavedRun(first,new StockGeneratorChecker.Done(new StockGeneratorChecker.Run(1,false),1,1),Map.of(),Map.of());
            var now=new StockGeneratorChecker.SavedRun(second,new StockGeneratorChecker.Done(new StockGeneratorChecker.Run(2,true),1,1),Map.of(),Map.of());
            var compared=StockGeneratorChecker.compare(old,now,List.of(P));
            check(compared!=null&&compared.at().equals(d.at())&&compared.before().equals(d.before())&&compared.after().equals(d.after()),"physical native label mismatch");
        }finally{try(var files=Files.walk(root)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        System.out.println("raw native saved palette names, first differing compound label, order-independent SNBT, late modern biome, and physical MCA compare");
    }

    private static void physicallySave(Path folder,ChunkPos pos,boolean changed)throws IOException{
        Files.createDirectories(folder);
        var b=ChunkNbtDocument.createFull(pos,-4);
        var fields=new LinkedHashMap<>(b.tag().children());
        fields.put("sections",new ListTag(10,List.of(section(-4,false,changed,false).tag())));
        try(var file=AnvilRegionFile.open(folder,pos.regionX(),pos.regionZ(),true)){
            b.withTag(new CompoundTag(fields)).writeTo(file,AnvilCompression.DEFLATE,0);
        }
    }
    private static void scan()throws IOException{
        Path root=Files.createTempDirectory("checker-first-difference");
        try{
            var a=root.resolve("first");var b=root.resolve("second");var missing=root.resolve("missing");
            var requested=StockGeneratorChecker.plan(new Area(31*16,0,32*16+15,31));
            var ordered=StockGeneratorChecker.scanOrder(requested);
            check(requested.equals(List.of(new ChunkPos(31,0),new ChunkPos(32,0),new ChunkPos(31,1),new ChunkPos(32,1))),"native generation row order");
            check(ordered.equals(List.of(new ChunkPos(31,0),new ChunkPos(31,1),new ChunkPos(32,0),new ChunkPos(32,1))),"native comparison region order");
            for(var pos:requested){
                physicallySave(a,pos,false);
                physicallySave(b,pos,pos.equals(new ChunkPos(31,1))||pos.equals(new ChunkPos(32,0)));
                if(!pos.equals(new ChunkPos(31,1)))physicallySave(missing,pos,false);
            }
            var first=new StockGeneratorChecker.SavedRun(a,new StockGeneratorChecker.Done(new StockGeneratorChecker.Run(1,false),4,1),Map.of(),Map.of());
            var second=new StockGeneratorChecker.SavedRun(b,new StockGeneratorChecker.Done(new StockGeneratorChecker.Run(2,true),4,2),Map.of(),Map.of());
            var absent=new StockGeneratorChecker.SavedRun(missing,second.done(),Map.of(),Map.of());
            var m=StockGeneratorChecker.compare(first,second,ordered);
            check(m.chunk().equals(new ChunkPos(31,1))&&m.at().equals(new BlockPos(31*16+5,-61,16+6))
                    &&m.kind().equals("block")&&m.compared().reversed(),"first physical difference in region order");
            try{StockGeneratorChecker.compare(first,absent,ordered);throw new AssertionError("missing physical chunk matched");}
            catch(IOException expected){check(expected.getMessage().contains("missing checker chunk"),"missing slot must be an error");}
            System.out.println("actual Anvil scan detects first mismatch across region boundary and refuses missing saved chunk");
        }finally{try(var files=Files.walk(root)){for(var file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);}}
    }
    private static CompoundTag entity(int parent,int passenger,Tag owner){
        var child=new CompoundTag(Map.of("id",id("pig"),"UUID",new IntArrayTag(new int[]{passenger,0,0,0})));
        return new CompoundTag(Map.of("id",id("boat"),"UUID",new IntArrayTag(new int[]{parent,0,0,0}),
                "Owner",owner,"Passengers",new ListTag(10,List.of(child))));
    }
    private static String digest(Path p)throws IOException{
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(p)));}
        catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static Tag tag(DataInputStream in)throws IOException{
        int n=in.readInt();check(n>0&&n<=8*1024*1024,"native tag length");
        byte[] bytes=in.readNBytes(n);check(bytes.length==n,"native tag bytes");return NbtCodec.readNetwork(bytes);
    }
    private static List<Tag> tags(DataInputStream in)throws IOException{
        int n=in.readInt();check(n>=0&&n<=1_000_000,"native tag list count");
        var result=new ArrayList<Tag>();for(int i=0;i<n;i++)result.add(tag(in));return List.copyOf(result);
    }
    private static void ticks(DataInputStream in,List<Saved> actual)throws IOException{
        check(in.readInt()==actual.size(),"native ordered tick count");
        for(var t:actual){
            var p=t.position();
            check(in.readInt()==t.kind()&&in.readInt()==p.x()&&in.readInt()==p.y()&&in.readInt()==p.z()
                    &&in.readInt()==t.delay()&&in.readInt()==t.priority(),"native ordered tick data");
        }
    }
    /** Compare physical Java saved terrain with actual independent native unlit
     * receipts. Native lighting/POI sidecars are not in this witness; the
     * checker separately compares their Java exact saved values across runs. */
    private static void nativeCenter(Path source,ChunkNbtDocument doc,List<CompoundTag> entities)throws IOException{
        var p=doc.position();boolean owner=p.equals(SHIP.getFirst());
        Path dense=source.resolve(p.x()+"_"+p.z()+".dense"),meta=source.resolve(p.x()+"_"+p.z()+".nbtlist");
        check(digest(dense).equals(owner?"9d4c4d9f83f5829886535486800a78ceafcd0c870190010e145be9450e675a62"
                :"152fcf8aa0dfbdbaf69ef42270948201b1ab9a4a64db72c14aeb7c4c71ce8bf9"),"native dense receipt");
        check(digest(meta).equals(owner?"523287ffa8405b63120c456a63ea83bfa5e51930f6dc19d930206cf0238b9d14"
                :"76d4f69e0f139f901f11d4cc5af9b1de5d398f59bfc5bc084bc3dda045728046"),"native metadata receipt");
        try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(dense)));
            var nbt=new DataInputStream(new BufferedInputStream(Files.newInputStream(meta)))){
            check(in.readInt()==0x43474631&&in.readInt()==p.x()&&in.readInt()==p.z(),"native dense header");
            int min=in.readInt(),height=in.readInt();check(min==-64&&height==384,"native bounds");
            for(var kind:List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)){
                var registry=kind==RuntimePalette.Kind.BLOCK_STATES?REG.blockStates():REG.biomes();
                for(int y=min>>4;y<(min+height)>>4;y++){
                    var palette=doc.section(y).orElseThrow().palette(kind,registry).orElseThrow();
                    for(int i=0;i<4096;i++)check(in.readInt()==palette.get(i),"native "+kind+" differs at "+p+" section "+y);
                }
            }
            var maps=(CompoundTag)doc.tag().children().get("Heightmaps");
            for(var key:List.of("WORLD_SURFACE","OCEAN_FLOOR","MOTION_BLOCKING","MOTION_BLOCKING_NO_LEAVES")){
                var values=new BitStorage(32-Integer.numberOfLeadingZeros(height),256,((LongArrayTag)maps.children().get(key)).value());
                for(int i=0;i<256;i++)check(in.readInt()==values.get(i)+min,"native heights "+key);
            }
            var post=SavedPostProcessing.offsets(doc,min,height/16);
            check(in.readInt()==post.size(),"native post section count");
            for(var section:post){check(in.readInt()==section.size(),"native post count");for(int v:section)check(in.readInt()==v,"native ordered post mark");}
            var queues=SavedChunkTicks.WORLDGEN.read(p,doc.tag());ticks(in,queues.blocks());ticks(in,queues.fluids());
            check(in.read()==-1,"native dense trailing bytes");
            check(GeneratorChunkDifference.same(tag(nbt),doc.tag().children().get("structures")),"native full structure metadata");
            var expectedBe=tags(nbt);check(GeneratorChunkDifference.same(ChunkSidecarNbt.mixedList(expectedBe),doc.tag().children().get("block_entities")),
                    "native ordered block entity metadata");
            check(GeneratorChunkDifference.entities(tags(nbt),entities),"native ordered entity metadata");
            check(nbt.read()==-1,"native trailing metadata");
        }
    }
    private static void actual(Path nativeSource)throws IOException{
        String[] env={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS","CALCITE_TEST_STRUCTURE_ASSETS","CALCITE_TEST_VANILLA_BUNDLE"};
        for(String key:env)if(System.getenv(key)==null){System.out.println("actual checker skipped; explicit stock exports not supplied");return;}
        var inputs=new StockGeneratorRenderer.Inputs(Path.of(System.getenv(env[0])),Path.of(System.getenv(env[1])),
                Path.of(System.getenv(env[2])),Path.of(System.getenv(env[3])),Path.of(System.getenv(env[4])));
        int[] inspected={0};long[] rawBytes={0};var scratch=new ArrayList<Path>();var exact=new HashMap<ChunkPos,byte[]>();
        var result=StockGeneratorChecker.check(inputs,42,WORLD,new Area(-736,448,-721,479),List.of(1,2),System.out::println,
                (run,folder,entities)->{
                    scratch.add(folder);
                    for(var p:SHIP)try(var region=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){
                        byte[] raw=region.read(p).orElseThrow();var doc=ChunkNbtDocument.read(raw);
                        byte[] prior=exact.putIfAbsent(p,raw);
                        if(prior!=null)check(Arrays.equals(prior,raw),"structure-positive shared terrain changed raw FULL bytes");
                        rawBytes[0]+=raw.length;
                        check(doc.status().orElse("").equals("minecraft:full"),"actual saved FULL center");
                        check(new ByteTag((byte)1).equals(doc.tag().children().get("isLightOn")),"actual settled light");
                        if(nativeSource!=null)nativeCenter(nativeSource,doc,entities.getOrDefault(p,List.of()));
                        inspected[0]++;
                    }
                });
        check(result.equal()&&result.chunks()==2&&result.runs().size()==3,"actual worker runs "+result);
        check(result.runs().stream().map(StockGeneratorChecker.Done::run).toList().equals(StockGeneratorChecker.runs(List.of(1,2))),"actual baseline/parallel/reversed");
        check(result.runs().getFirst().peakActive()==1&&result.runs().get(1).peakActive()==2&&result.runs().get(2).peakActive()==2,
                "both actual workers active concurrently");
        check(inspected[0]==6&&scratch.stream().noneMatch(Files::exists),"all six physical saves inspected, checker folders removed");
        var serial=result.runs().getFirst();
        int union=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(SHIP,1)).size();
        int rechecked=SHIP.stream().mapToInt(p->FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(p,1)).size()).sum();
        check(serial.sharedPairs()==0&&serial.sharedTerrainPairs()==1&&serial.sharedGeneratedTerrain()==union
                &&serial.sharedStructureProofs()==union&&serial.verifiedStructureBases()==rechecked,
                "actual structure-positive terrain proofs absent "+serial);
        for(var run:result.runs().subList(1,3))check(run.sharedStructureProofs()==0,"independent structure controls shared proof");
        System.out.printf("structure-positive checker: %d immutable bases / %d independent exact proofs, %d adapted bases, %d raw FULL bytes equal%n",
                union,rechecked,serial.sharedAdaptedBases(),rawBytes[0]);
        System.out.println("actual 2-center normal stock shipwreck, widths 1/2/reversed2, six FULL saves, all Java terrain/light/ordered entities/metadata/POIs exact");
        if(nativeSource!=null)System.out.println("6/6 independently native-exact saved terrain, biomes, heights, ordered post/ticks, starts and full ordered block entity/entity metadata");
    }
    public static void main(String[] args)throws Exception{
        planning();scan();rawPaletteDifference();
        String fixtureOut=System.getenv("CALCITE_CHECK_GENERATOR_FIXTURE_OUT"),nativeSource=System.getenv("CALCITE_TEST_NATIVE_STRUCTURE_SCENE_WITNESS");
        differences(fixtureOut==null?null:Path.of(fixtureOut));
        actual(nativeSource==null?null:Path.of(nativeSource));
    }
}
