package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPInputStream;

/** CAL-3243 native late-data cut: a real plain stock feature turn writes
 * into an already decorated marked old physical neighbor, without replaying it. */
public final class MarkedLateRetrogenTest {
    private static final String DIM="minecraft:overworld";
    private static final long SEED=42;
    private static final ChunkPos BORDER=new ChunkPos(0,0),CENTER=new ChunkPos(1,-1);
    private static final NoiseTerrain.Level LEVEL=new NoiseTerrain.Level(-64,384);
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final List<WorldChunk.Heightmap> FINAL=List.of(WorldChunk.Heightmap.WORLD_SURFACE,
            WorldChunk.Heightmap.OCEAN_FLOOR,WorldChunk.Heightmap.MOTION_BLOCKING,WorldChunk.Heightmap.MOTION_BLOCKING_NO_LEAVES);
    private static final CompoundTag MARKER=new CompoundTag(Map.of("target_status",new StringTag("minecraft:full"),
            "statuses_to_rerun",new ListTag(8,List.of(new StringTag("minecraft:biomes"),new StringTag("minecraft:terrain"),
                    new StringTag("minecraft:features"))),"has_below_zero_retrogen",new ByteTag((byte)1)));
    private static void check(boolean yes,String message){if(!yes)throw new AssertionError(message);}

    private record NativeRow(int[] blocks,int[] floor,int[] surface,List<List<Integer>> marks,int[][] heights){}
    private record NativeInputs(Map<ChunkPos,NativeRow> before,Map<ChunkPos,NativeRow> after,Map<ChunkPos,NativeRow> pristine){}
    private static int[] ints(DataInputStream in,int n)throws IOException{
        int[] values=new int[n];for(int i=0;i<n;i++)values[i]=in.readInt();return values;
    }
    private static NativeRow row(DataInputStream in,boolean decorated)throws IOException{
        int[] blocks=new int[LEVEL.height()*256];int at=0,rows=in.readInt();
        for(int i=0;i<rows;i++){
            int state=in.readInt(),count=in.readInt();check(count>0&&at+count<=blocks.length,"native state runs");
            Arrays.fill(blocks,at,at+count,state);at+=count;
        }
        check(at==blocks.length,"native complete state column");
        int[] floor=ints(in,256),surface=ints(in,256);
        var marks=new ArrayList<List<Integer>>();
        for(int i=0;i<24;i++)marks.add(Arrays.stream(ints(in,in.readInt())).boxed().toList());
        int[][] heights=new int[4][];
        if(decorated){
            for(int i=0;i<4;i++)heights[i]=ints(in,256);
            check(in.readInt()==0&&in.readInt()==0&&in.readInt()==0&&in.readInt()==0,"native no sidecar/tick rows");
        }else heights=finalHeights(blocks);
        return new NativeRow(blocks,floor,surface,List.copyOf(marks),heights);
    }
    private static int[][] finalHeights(int[] blocks){
        var values=new int[4][256];var props=ChunkProperties.vanilla26_4_1();
        for(int k=0;k<4;k++)for(int i=0;i<256;i++){
            values[k][i]=LEVEL.minY();
            for(int y=LEVEL.topExclusive()-1;y>=LEVEL.minY();y--){
                int s=blocks[(y-LEVEL.minY())*256+i];
                if(props.height(s,FINAL.get(k).mask())){values[k][i]=y+1;break;}
            }
        }
        return values;
    }
    private static Map<ChunkPos,NativeRow> features(byte[] raw)throws IOException{
        try(var in=new DataInputStream(new ByteArrayInputStream(raw))){
            var rows=new LinkedHashMap<ChunkPos,NativeRow>();int n=in.readInt();
            for(int i=0;i<n;i++)rows.put(new ChunkPos(in.readInt(),in.readInt()),row(in,true));
            check(in.readInt()==0&&in.read()==-1,"native no POIs/trailing data");return rows;
        }
    }
    private static void carvers(byte[] raw,List<ChunkPos> order,Map<ChunkPos,NativeRow> rows)throws IOException{
        try(var in=new DataInputStream(new ByteArrayInputStream(raw))){
            for(var p:order)rows.put(p,row(in,false));
            check(in.read()==-1,"native complete carver rows");
        }
    }
    private static NativeInputs nativeInputs()throws Exception{
        try(var raw=MarkedLateRetrogenTest.class.getResourceAsStream("/calcite/world/native-marked-late-retrogen.bin.gz");
            var in=new DataInputStream(new GZIPInputStream(Objects.requireNonNull(raw)))){
            String[] hashes={"b88fd377029a1a4687481b3f0edd3c1c60c2e81045d3520f707ce43d6f1adb5d",
                    "1587034239140513d232e388ea97a6aeb07f90b995afb77e96fee453579eac7d",
                    "b93522ec1967567e726949e8a4f81af6d5032486eafcaea5e0ef3113aeb59661",
                    "0329ed4eabe386b3d3d8b270b552563d22dc2c6a2b7c70b380e22ff2ee628b9a"};
            byte[][] blobs=new byte[hashes.length][];
            for(int i=0;i<blobs.length;i++){
                blobs[i]=in.readNBytes(in.readInt());
                check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(blobs[i])).equals(hashes[i]),"native independent fixture hash");
            }
            check(in.read()==-1,"complete native fixture");
            var before=features(blobs[0]);var after=features(blobs[1]);var pristine=new LinkedHashMap<ChunkPos,NativeRow>();
            carvers(blobs[2],FeatureDependencyPlan.window(BORDER,1).stream().filter(p->!p.equals(BORDER)).toList(),pristine);
            carvers(blobs[3],FeatureDependencyPlan.window(CENTER,1).stream().filter(p->!before.containsKey(p)).toList(),pristine);
            var a=before.get(CENTER);var b=pristine.get(CENTER);
            check(Arrays.equals(a.blocks,b.blocks)&&Arrays.equals(a.floor,b.floor)&&Arrays.equals(a.surface,b.surface)&&a.marks.equals(b.marks),
                    "native first op must leave center terrain/marks pristine");
            return new NativeInputs(before,after,pristine);
        }
    }

    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var f=new LinkedHashMap<>(doc.tag().children());f.put(key,value);return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument without(ChunkNbtDocument doc,String key){
        var f=new LinkedHashMap<>(doc.tag().children());f.remove(key);return doc.withTag(new CompoundTag(f));
    }
    private static ChunkNbtDocument retarget(ChunkNbtDocument doc,String target){
        var marker=new LinkedHashMap<>(((CompoundTag)doc.tag().children().get("retrogen")).children());
        marker.put("target_status",new StringTag("minecraft:"+target));return with(doc,"retrogen",new CompoundTag(marker));
    }
    private static CompoundTag heights(NativeRow row){
        var out=new LinkedHashMap<String,Tag>();
        out.put("OCEAN_FLOOR_WG",heightWords(row.floor));out.put("WORLD_SURFACE_WG",heightWords(row.surface));
        for(int i=0;i<4;i++)out.put(FINAL.get(i).name(),heightWords(row.heights[i]));
        return new CompoundTag(out);
    }
    private static LongArrayTag heightWords(int[] values){
        var bits=new BitStorage(9,256);
        for(int i=0;i<256;i++){
            check(values[i]>=LEVEL.minY()&&values[i]<=LEVEL.topExclusive(),"native absolute height");
            bits.set(i,values[i]-LEVEL.minY());
        }
        return new LongArrayTag(bits.words());
    }
    private static ChunkNbtDocument document(ChunkPos at,NativeRow row,boolean marked){
        var f=new LinkedHashMap<>(ChunkNbtDocument.createFull(at,-4).tag().children());
        f.put("status",new StringTag(marked?"minecraft:features":"minecraft:full"));
        f.put("isLightOn",new ByteTag((byte)(marked?0:1)));
        f.put("LastUpdate",new LongTag(89));f.put("InhabitedTime",new LongTag(93));
        if(marked){
            f.put("retrogen",MARKER);f.put("fixture:old_no_blend",new IntTag(3243));
            f.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(Map.of()),"References",new CompoundTag(Map.of()))));
        }
        var body=new ArrayList<Tag>();int plains=REG.biomes().decode(new StringTag("minecraft:plains"));
        var biomes=new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains);
        var noise=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),plains);
        for(int i=0;i<24;i++){
            var block=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),row.blocks[i*4096]);
            for(int j=0;j<4096;j++)block.set(j,row.blocks[i*4096+j]);
            var section=ChunkSectionNbt.create(i-4).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),block)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),biomes)
                    .withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),noise);
            body.add(section.tag());
        }
        f.put("sections",new ListTag(10,body));f.put("Heightmaps",heights(row));
        var post=new ArrayList<Tag>();
        for(var marks:row.marks){var tags=marks.stream().map(v->(Tag)new ShortTag((short)(int)v)).toList();
            post.add(new ListTag(tags.isEmpty()?0:2,tags));}
        f.put("PostProcessing",new ListTag(9,post));
        return ChunkNbtDocument.createFull(at,-4).withTag(new CompoundTag(f));
    }
    private static NativeRow realStockTerrain(CarverTerrain terrain,ChunkPos p){
        var chunk=terrain.chunk(p.x(),p.z(),LEVEL);
        int[] states=new int[LEVEL.height()*256],floor=new int[256],surface=new int[256];
        for(int y=-64;y<320;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++)
            states[(y+64)*256+z*16+x]=chunk.state(x,y,z);
        for(int z=0;z<16;z++)for(int x=0;x<16;x++){
            floor[z*16+x]=chunk.oceanFloor(x,z);surface[z*16+x]=chunk.worldSurface(x,z);
        }
        var marks=new ArrayList<List<Integer>>();for(int s=-4;s<20;s++)marks.add(chunk.fluidUpdates(s));
        return new NativeRow(states,floor,surface,List.copyOf(marks),finalHeights(states));
    }
    private static void settings(Path root)throws Exception{
        var path=root.resolve("data/minecraft/world_gen_settings.dat");var image=WorldTimeFiles.Image.capture(path);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var f=new LinkedHashMap<>(prior.children());var dims=new LinkedHashMap<>(((CompoundTag)f.get("dimensions")).children());
        var biome=new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains")));
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",biome)))));
        f.put("dimensions",new CompoundTag(dims));f.put("generate_structures",new ByteTag((byte)0));f.put("seed",new LongTag(SEED));
        WorldTimeFiles.writeSavedData(image,new CompoundTag(f),ignored->{});
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var p=doc.position();try(var file=AnvilRegionFile.open(folder,p.regionX(),p.regionZ(),true)){
            doc.writeTo(file,AnvilCompression.DEFLATE,71);
        }
    }
    private static Optional<byte[]> read(Path folder,ChunkPos p)throws IOException{
        try(var file=AnvilRegionFile.openReadOnly(folder,p.regionX(),p.regionZ())){return file.read(p);}
        catch(NoSuchFileException absent){return Optional.empty();}
    }
    private static void compareNative(ChunkNbtDocument doc,NativeRow row,boolean compareMarks)throws IOException{
        var actual=SavedTerrainColumns.blocks(doc,LEVEL);var properties=ChunkProperties.vanilla26_4_1();int air=SurfaceAssets.state("minecraft:air");
        // The native probe writes all-air sections as air, per rig.surface.write.
        for(int i=0;i<24;i++){
            boolean empty=true;for(int j=i*4096;j<(i+1)*4096;j++)if(!properties.air(actual[j])){empty=false;break;}
            if(empty)Arrays.fill(actual,i*4096,(i+1)*4096,air);
        }
        if(!Arrays.equals(actual,row.blocks)){
            int differences=0,first=-1;for(int i=0;i<actual.length;i++)if(actual[i]!=row.blocks[i]){if(first<0)first=i;differences++;}
            throw new AssertionError("native block differences at "+doc.position()+": "+differences+", first "+first+" "+actual[first]+"/"+row.blocks[first]);
        }
        var fields=((CompoundTag)doc.tag().children().get("Heightmaps")).children();
        for(int k=0;k<4;k++)check(heightWords(row.heights[k]).equals(fields.get(FINAL.get(k).name())),"native heightmap "+FINAL.get(k));
        if(compareMarks)check(SavedPostProcessing.offsets(doc,-64,24).equals(row.marks),"native marks");
    }
    private static byte[] layer(int salt){
        byte[] out=new byte[2048];for(int i=0;i<out.length;i++)out[i]=(byte)(i*29+salt);
        return out;
    }
    private static ChunkNbtDocument latestLight(ChunkNbtDocument doc){
        // Exact native add_light order: below, interior rows, above.
        var rows=new ArrayList<Tag>();
        rows.add(ChunkSectionNbt.create(-5).withLight(false,NibbleLayer.fromBytes(layer(17))).tag());
        for(var section:doc.sections()){
            if(section.y()==0)section=section.withLight(true,NibbleLayer.fromBytes(layer(29)))
                    .withLight(false,NibbleLayer.fromBytes(layer(55)));
            if(section.y()==2)section=section.withLight(false,NibbleLayer.fromBytes(new byte[2048]));
            rows.add(section.tag());
        }
        rows.add(ChunkSectionNbt.create(20).withLight(true,NibbleLayer.fromBytes(layer(101))).tag());
        return with(doc,"sections",new ListTag(10,rows));
    }
    private static ChunkNbtDocument noSavedLight(ChunkNbtDocument doc){
        var rows=new ArrayList<Tag>();
        for(var section:doc.sections())if(section.y()>=-4&&section.y()<20){
            var fields=new LinkedHashMap<>(section.tag().children());
            fields.remove("SkyLight");fields.remove("BlockLight");rows.add(new CompoundTag(fields));
        }
        return with(doc,"sections",new ListTag(10,rows));
    }
    private static ChunkNbtDocument onlyLatestZero(ChunkNbtDocument doc){
        var plain=noSavedLight(doc);var section=plain.section(1).orElseThrow();
        return plain.withSection(section.withLight(false,NibbleLayer.fromBytes(new byte[2048])));
    }
    private static void exactLatestZero(ChunkNbtDocument doc){
        check(doc.sections().size()==24&&nativeLayerHash(doc,1,false).equals("2937223237197546277"),"latest explicit zero replaces whole prior light cut");
        for(var section:doc.sections()){
            check(section.light(true).isEmpty(),"older sky layer leaked into newest cut");
            if(section.y()!=1)check(section.light(false).isEmpty(),"older block layer leaked into newest cut");
        }
    }
    private static String nativeLayerHash(ChunkNbtDocument doc,int section,boolean sky){
        byte[] raw=doc.section(section).orElseThrow().light(sky).orElseThrow().toBytes();
        check(raw.length==2048,"native exact layer length");
        long hash=0xcbf29ce484222325L;
        for(byte value:raw)hash=(hash^(value&255))*0x100000001b3L;
        return Long.toUnsignedString(hash);
    }
    private static void exactLight(ChunkNbtDocument a,ChunkNbtDocument b){
        check(a.sections().size()==26&&b.sections().size()==26,"native saved light boundary rows");
        for(int y=-5;y<=20;y++){
            var row=a.section(y).orElseThrow();var expected=b.section(y).orElseThrow();
            for(String name:List.of("SkyLight","BlockLight"))
                check(Objects.equals(row.tag().children().get(name),expected.tag().children().get(name)),
                        "native retained raw light layer "+y+" "+name);
        }
        // Actual native SavedLight.taken_from -> ChunkData.add_light
        // source-extraction receipt, independently generated from native functions.
        check(nativeLayerHash(a,-5,false).equals("18065668452877611813")
                &&nativeLayerHash(a,0,false).equals("6951834552101421861")
                &&nativeLayerHash(a,0,true).equals("1866184142881370917")
                &&nativeLayerHash(a,2,false).equals("2937223237197546277")
                &&nativeLayerHash(a,20,true).equals("17152617439312397093"),"independent native light data hashes");
        check(Arrays.equals(a.section(0).orElseThrow().light(true).orElseThrow().toBytes(),layer(29))
                &&Arrays.equals(a.section(0).orElseThrow().light(false).orElseThrow().toBytes(),layer(55))
                &&Arrays.equals(a.section(2).orElseThrow().light(false).orElseThrow().toBytes(),new byte[2048]),
                "nonempty and explicit-zero light bytes");
    }

    public static void main(String... args)throws Exception{
        String mode=args.length==1?args[0]:"plain";
        boolean newestLayer=mode.equals("light");
        boolean initialLayer=Set.of("replace","fallback","direct","early_reached").contains(mode);
        boolean early=mode.startsWith("early_");
        String[] keys={"CALCITE_TEST_SURFACE_ASSETS","CALCITE_TEST_CARVER_ASSETS","CALCITE_TEST_FEATURE_FACTS"};
        for(var key:keys)if(System.getenv(key)==null){System.out.println("needs pinned stock assets");System.exit(77);}
        var surfaces=SurfaceAssets.open(Path.of(System.getenv(keys[0])));var carvers=CarverAssets.open(Path.of(System.getenv(keys[1])));
        var facts=Path.of(System.getenv(keys[2]));var source=ClimateBiomeSource.read(Map.of("type","minecraft:fixed","biome","minecraft:plains"));
        var nativeData=nativeInputs();
        var beforeNative=nativeData.before.get(BORDER);var afterNative=nativeData.after.get(BORDER);
        int changed=0;for(int i=0;i<beforeNative.blocks.length;i++)if(beforeNative.blocks[i]!=afterNative.blocks[i]){
            check(i>=64*256,"native adjacent changes not above-zero");changed++;
        }
        check(changed==39,"native actual adjacent feature writes");
        var root=Files.createTempDirectory("native-marked-late-retrogen");
        try{
            SavedWorldStartTest.setUp(root);settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            // setUp seeds a fixture FULL around the old spawn; the actual
            // native second feature center must be absent while requested.
            try(var region=AnvilRegionFile.open(folder,CENTER.regionX(),CENTER.regionZ(),false)){region.clear(CENTER,71);}
            check(read(folder,CENTER).isEmpty(),"fresh center fixture absent");
            var old=document(BORDER,beforeNative,true);
            if(initialLayer)old=latestLight(old);
            if(early){
                old=retarget(old,mode.equals("early_init")||mode.equals("early_reached")?"initialize_light":"light");
                if(mode.equals("early_light_init"))old=with(old,"status",new StringTag("minecraft:initialize_light"));
                check(LegacyProtoCompletion.parkedNeedsSpawnProof(old),"native early target still has original-mob obligation");
            }
            var originalMarker=old.tag().children().get("retrogen");
            check(!LegacyProtoCompletion.parkedRetrogen(old,-64,24)&&!SavedPostProcessing.supported(old,-64,24),
                    "late admission must not widen the existing own post-processing/promotion proof");
            check(LegacyProtoCompletion.markedLateWritable(old,BOUNDS),"marked native no-blend physical shape");
            check(!LegacyProtoCompletion.markedLateWritable(with(old,"blending_data",new CompoundTag(Map.of(
                    "min_section",new IntTag(0),"max_section",new IntTag(16)))),BOUNDS),"unproved old area must remain outside late shape");
            compareNative(old,beforeNative,true);
            var fullSlots=new LinkedHashMap<ChunkPos,byte[]>();
            // Native rig's exact pre-second-op 3x3 terrain, including
            // native unmodified carver rows for chunks it had not touched.
            // Other existing dependency slots use actual stock generated
            // terrain; they are not decorated again or written in this cut.
            var terrain=new CarverTerrain(surfaces,carvers,DIM,SEED,source,null,null);
            var required=FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(CENTER,1));
            for(var p:required.stream().sorted(Comparator.comparingInt(ChunkPos::x).thenComparingInt(ChunkPos::z)).toList()){
                if(p.equals(CENTER))continue;
                if(p.equals(BORDER)){write(folder,old);continue;}
                var nativeRow=nativeData.before.get(p);
                if(nativeRow==null)nativeRow=nativeData.pristine.get(p);
                if(nativeRow==null)nativeRow=realStockTerrain(terrain,p);
                var full=document(p,nativeRow,false);write(folder,full);fullSlots.put(p,full.bytes());
            }
            byte[] expectedCold;
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);
                var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                var cohort=gen.begin(CENTER,disk.neighbors(CENTER));
                int passes=0;for(;;){
                    var p=cohort.nextDecoration();if(p!=null){check(p.equals(CENTER),"native old neighbor replayed feature pass");passes++;}
                    if(!cohort.advance())break;
                }
                var columns=cohort.take().orElseThrow();var late=cohort.lateDecorations();
                check(passes==1&&late.size()==1&&late.getFirst().marked()!=null&&late.getFirst().before().position().equals(BORDER),"actual opaque marked adjacent receipt");
                var delta=late.getFirst();
                if(initialLayer)exactLight(delta.after(),old);
                compareNative(delta.after(),afterNative,true);
                check(LateProtoDecoration.retainsMetadata(old,delta.after()),"marked native late data lost old metadata");
                for(String key:List.of("retrogen","PostProcessing","block_ticks","fluid_ticks","structures"))
                    check(Objects.equals(old.tag().children().get(key),delta.after().tag().children().get(key)),"native pending metadata changed: "+key);
                var made=FreshStockLighting.finish(CENTER,columns,gen.sky(),TICKS,0);
                compareNative(made.document(),nativeData.after.get(CENTER),true);
                check(Arrays.equals(read(folder,BORDER).orElseThrow(),old.bytes())&&read(folder,CENTER).isEmpty(),"worker published outside owner");
                try{
                    disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},
                            List.of(new StockWorldGeneration.LateDecoration(old,delta.after())));
                    throw new AssertionError("generic delta published marked old data");
                }catch(IOException refused){check(refused.getMessage().contains("invalid marked late retrogen receipt"),refused.toString());}
                check(disk.publishForTicket(CENTER,made,new AtomicBoolean(false),ignored->{},late).isEmpty(),"withdrawn marked old delta");
                // Both valid existing sidecar types must be left exactly
                // as found; even an empty sidecar is a different owner.
                var poi=folder.getParent().resolve("poi");
                check(new GeneratedPoiAnvil(poi).initializeIfAbsent(BORDER,-4,24,List.<PoiChunkData.Record>of(),71,()->{}),"physical POI fixture");
                var poiRaw=read(poi,BORDER).orElseThrow();
                check(disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                        &&Arrays.equals(read(poi,BORDER).orElseThrow(),poiRaw)&&Arrays.equals(read(folder,BORDER).orElseThrow(),old.bytes()),
                        "marked late border overwrote existing POI sidecar");
                try(var file=AnvilRegionFile.open(poi,BORDER.regionX(),BORDER.regionZ(),false)){file.clear(BORDER,71);}
                var entities=folder.getParent().resolve("entities");
                var entityRaw=ChunkSidecarNbt.write(new CompoundTag(Map.of("DataVersion",new IntTag(ChunkNbtDocument.DATA_VERSION_26_4_1),
                        "Position",new IntArrayTag(new int[]{BORDER.x(),BORDER.z()}),"Entities",new ListTag(0,List.of()))));
                try(var file=AnvilRegionFile.open(entities,BORDER.regionX(),BORDER.regionZ(),true)){
                    file.write(BORDER,entityRaw,AnvilCompression.DEFLATE,71);
                }
                check(disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                        &&Arrays.equals(read(entities,BORDER).orElseThrow(),entityRaw)&&Arrays.equals(read(folder,BORDER).orElseThrow(),old.bytes()),
                        "marked late border overwrote existing entity sidecar");
                try(var file=AnvilRegionFile.open(entities,BORDER.regionX(),BORDER.regionZ(),false)){file.clear(BORDER,71);}

                var newerMarker=new LinkedHashMap<>(((CompoundTag)originalMarker).children());newerMarker.put("target_status",new StringTag("minecraft:spawn"));
                var stale=with(old,"retrogen",new CompoundTag(newerMarker));write(folder,stale);
                check(disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                        &&Arrays.equals(read(folder,BORDER).orElseThrow(),stale.bytes())&&read(folder,CENTER).isEmpty(),"changed old marker must win");
                var latest=with(with(with(old,"status",new StringTag("minecraft:initialize_light")),"LastUpdate",new LongTag(101)),"InhabitedTime",new LongTag(103));
                var expect=with(with(with(delta.after(),"status",new StringTag("minecraft:initialize_light")),"LastUpdate",new LongTag(101)),"InhabitedTime",new LongTag(103));
                if(newestLayer){
                    latest=latestLight(latest);expect=latestLight(expect);
                    check(LegacyProtoCompletion.markedLateWritable(latest,BOUNDS)&&LegacyProtoCompletion.markedLateNewest(latest,BOUNDS),
                            "valid typed opaque retained light");
                    var row=latest.section(0).orElseThrow();var invalid=new LinkedHashMap<>(row.tag().children());
                    invalid.put("SkyLight",new ByteArrayTag(new byte[2047]));
                    var malformed=latest.withSection(new ChunkSectionNbt(new CompoundTag(invalid)));write(folder,malformed);
                    check(!LegacyProtoCompletion.markedLateNewest(malformed,BOUNDS)
                            &&disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                            &&Arrays.equals(read(folder,BORDER).orElseThrow(),malformed.bytes()),"malformed newest light array won its slot");
                    var blocks=row.palette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates()).orElseThrow();
                    blocks.set(0,blocks.get(0)==0?1:0);
                    var changedTerrain=latest.withSection(row.withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks));write(folder,changedTerrain);
                    check(disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                            &&Arrays.equals(read(folder,BORDER).orElseThrow(),changedTerrain.bytes()),"changed newest terrain won its slot");
                    var changedMetadata=with(latest,"fixture:changed_owner",new IntTag(1));write(folder,changedMetadata);
                    check(disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                            &&Arrays.equals(read(folder,BORDER).orElseThrow(),changedMetadata.bytes()),"changed newest metadata won its slot");
                }
                if(initialLayer){
                    switch(mode){
                        case "replace"->{latest=onlyLatestZero(latest);expect=onlyLatestZero(expect);}
                        case "fallback"->latest=noSavedLight(latest);
                        case "direct"->{latest=old;expect=delta.after();}
                        case "early_reached"->{
                            // The newer server save has now reached the
                            // exact INIT target; no latest light means
                            // the native original complete light fallback.
                            latest=without(noSavedLight(latest),"retrogen");expect=without(expect,"retrogen");
                        }
                        default->throw new AssertionError(mode);
                    }
                    check(mode.equals("early_reached")?LegacyProtoCompletion.markedLateReachedNewest(old,latest,BOUNDS)
                            :LegacyProtoCompletion.markedLateNewest(latest,BOUNDS),"typed initial/latest light fallback shape");
                }
                if(early){
                    if(mode.equals("early_init")||mode.equals("early_light_features")){
                        latest=with(latest,"status",new StringTag("minecraft:features"));
                        expect=with(expect,"status",new StringTag("minecraft:features"));
                    }
                    var invalid=mode.equals("early_reached")?with(latest,"retrogen",originalMarker):without(latest,"retrogen");
                    write(folder,invalid);
                    check(disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).isEmpty()
                            &&Arrays.equals(read(folder,BORDER).orElseThrow(),invalid.bytes())&&read(folder,CENTER).isEmpty(),
                            "arbitrary marker retention/removal overwrote newest old source");
                }
                write(folder,latest);
                check(Arrays.equals(read(folder,BORDER).orElseThrow(),latest.bytes()),"exact raw latest before publication");
                var result=disk.publishForTicket(CENTER,made,new AtomicBoolean(true),ignored->{},late).orElseThrow();
                expectedCold=expect.bytes();
                check(Arrays.equals(result.document().bytes(),made.document().bytes())
                        &&Arrays.equals(read(folder,BORDER).orElseThrow(),expect.bytes()),"newer old stage/times and exact native block write");
                var physical=ChunkNbtDocument.read(read(folder,BORDER).orElseThrow());
                compareNative(physical,afterNative,true);
                if(newestLayer){exactLight(physical,latest);exactLight(physical,expect);}
                if(initialLayer){
                    if(mode.equals("replace"))exactLatestZero(physical);else exactLight(physical,expect);
                }
                try(var file=AnvilRegionFile.openReadOnly(folder,BORDER.regionX(),BORDER.regionZ())){
                    check(Arrays.equals(file.read(BORDER).orElseThrow(),expect.bytes()),"physical marked late raw");
                }
                System.out.println("native marked late: "+changed+" exact above-zero neighbor changes, center "+made.document().bytes().length+" and border "+expect.bytes().length+" raw bytes; no own feature or sidecars"+(newestLayer?", 5 exact latest raw light layers incl explicit zero and two boundaries"
                        :initialLayer?", native retained light "+mode:early?", native early target "+mode:""));
            }
            try(var owner=SavedWorldStart.open(root)){
                var gen=owner.stockGeneration(DIM,surfaces,carvers,facts,null);var disk=owner.openStockChunkStorage(DIM,gen.settings(),TICKS,FreshStockLighting::project);
                var full=disk.load(CENTER).orElseThrow();compareNative(full.document(),nativeData.after.get(CENTER),true);
                var border=ChunkNbtDocument.read(read(folder,BORDER).orElseThrow());compareNative(border,afterNative,true);
                check(Arrays.equals(border.bytes(),expectedCold),"exact cold raw newest marked body");
                if(newestLayer||initialLayer&&!mode.equals("replace"))exactLight(border,latestLight(document(BORDER,beforeNative,true)));
                if(mode.equals("replace"))exactLatestZero(border);
                check((mode.equals("early_reached")?!border.tag().children().containsKey("retrogen")
                        :Objects.equals(border.tag().children().get("retrogen"),originalMarker))
                        &&new LongTag(mode.equals("direct")?89:101).equals(border.tag().children().get("LastUpdate"))
                        &&new LongTag(mode.equals("direct")?93:103).equals(border.tag().children().get("InhabitedTime"))
                        &&border.status().orElseThrow().equals(Set.of("direct","early_init","early_light_features").contains(mode)?"minecraft:features":"minecraft:initialize_light"),"cold marked old metadata");
                try{
                    var read=disk.readForTicket(BORDER,new AtomicBoolean(true),gen,null);
                    check(read instanceof TicketedStockChunks.SavedRead.Loaded l&&l.body().isEmpty(),"marked late changed own promotion approval");
                }catch(UnsupportedOperationException|IOException refused){/* prior own-promotion guard remains */}
                check(Arrays.equals(read(folder,BORDER).orElseThrow(),border.bytes()),"unsupported own promotion changed physical marked neighbor");
            }
            for(var e:fullSlots.entrySet())check(Arrays.equals(read(folder,e.getKey()).orElseThrow(),e.getValue()),"existing FULL owner changed");
            System.out.println(fullSlots.size()+" unchanged physical FULL slots, cold native rows exact; forged/withdrawn/stale marker/existing POI+entity sidecar and own-promotion refusal");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("ok");
    }
}
