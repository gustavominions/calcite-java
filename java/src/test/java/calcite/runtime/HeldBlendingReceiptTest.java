package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPOutputStream;

/** Native Scheduler.blended → current exact old held FULL → next existing
 * ordinary save. The read-only cohort and unheld/retired/stale old bodies
 * receive no writes, no tickets and no dirty marks. */
public final class HeldBlendingReceiptTest {
    private static final String DIM="minecraft:overworld";
    private static final ChunkPos NEW=new ChunkPos(32,32),OLD=new ChunkPos(36,32),RELEASED=new ChunkPos(36,33),
            UNHELD=new ChunkPos(37,32),STALE=new ChunkPos(36,31);
    private static final List<ChunkPos> OLD_POS=List.of(OLD,RELEASED,UNHELD,STALE);
    private static final int MIN=-64,SECTIONS=24;
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(MIN,SECTIONS,true);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final int STONE=state("stone"),DEEP=state("deepslate"),GRASS=state("grass_block");
    private static void check(boolean yes,String what){if(!yes)throw new AssertionError(what);}
    private static int state(String name){return REG.blockStates().decode(new StringTag("minecraft:"+name));}
    private static final class Immediate extends AbstractExecutorService{
        private boolean shutdown;
        public void execute(Runnable r){if(shutdown)throw new RejectedExecutionException();r.run();}
        public void shutdown(){shutdown=true;}
        public List<Runnable> shutdownNow(){shutdown=true;return List.of();}
        public boolean isShutdown(){return shutdown;}
        public boolean isTerminated(){return shutdown;}
        public boolean awaitTermination(long t,TimeUnit u){return shutdown;}
    }
    private static ChunkNbtDocument with(ChunkNbtDocument doc,String key,Tag value){
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put(key,value);return doc.withTag(new CompoundTag(fields));
    }
    private static int height(int mode,int x,int z){return 48+mode*5+(13*x+7*z)%17;}
    private static ChunkNbtDocument body(ChunkPos at,int mode){
        var doc=ChunkNbtDocument.createFull(at,MIN>>4);
        var sections=new ArrayList<Tag>();int plains=REG.biomes().decode(new StringTag("minecraft:plains"));
        for(int i=0;i<SECTIONS;i++){
            int bottom=MIN+i*16;
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),mode>=0&&bottom<0?DEEP:0);
            if(mode>=0&&bottom>=0&&bottom<=80){
                for(int y=0;y<16;y++)for(int z=0;z<16;z++)for(int x=0;x<16;x++){
                    int h=height(mode,x,z),yy=bottom+y;
                    if(yy<=h)palette.set(x,y,z,yy==h?GRASS:STONE);
                }
            }
            var sec=ChunkSectionNbt.create((MIN>>4)+i).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),palette)
                    .withPalette(RuntimePalette.Kind.BIOMES,REG.biomes(),new RuntimePalette(RuntimePalette.Kind.BIOMES,REG.biomes().size(),plains));
            sections.add(sec.tag());
        }
        doc=with(with(doc,"sections",new ListTag(10,sections)),"isLightOn",new ByteTag((byte)1));
        if(mode>=0){
            var fields=new HashMap<String,Tag>();fields.put("min_section",new IntTag(0));fields.put("max_section",new IntTag(16));
            if(mode==1){var heights=new ArrayList<Tag>(Collections.nCopies(16,new FloatTag(Float.MAX_VALUE)));
                // The actual known first edge column, whose cached value
                // must be retained while the native scheduler fills new ones.
                heights.set(0,new FloatTag(height(mode,12,0)));fields.put("heights",new ListTag(5,heights));}
            doc=with(doc,"blending_data",new CompoundTag(fields));
        }
        return doc;
    }
    private static void write(Path folder,ChunkNbtDocument doc)throws IOException{
        var at=doc.position();try(var region=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(region,AnvilCompression.DEFLATE,71);}
    }
    private static byte[] read(Path folder,ChunkPos at)throws IOException{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static void delete(Path root)throws IOException{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    private static CompoundTag settings(Path root)throws Exception{
        var file=root.resolve("data/minecraft/world_gen_settings.dat");NbtCodec.Named raw;
        try(var input=Files.newInputStream(file)){raw=NbtCodec.readCompressedNamed(input,NbtCodec.DEFAULT_LIMITS);}
        var envelope=new LinkedHashMap<>(((CompoundTag)raw.tag()).children());var prior=new LinkedHashMap<>(((CompoundTag)envelope.get("data")).children());
        var dims=new LinkedHashMap<>(((CompoundTag)prior.get("dimensions")).children());
        dims.put(DIM,new CompoundTag(Map.of("type",new StringTag(DIM),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(DIM),"biome_source",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains"))))))));
        prior.put("dimensions",new CompoundTag(dims));prior.put("generate_structures",new ByteTag((byte)0));prior.put("seed",new LongTag(42));
        var data=new CompoundTag(prior);envelope.put("data",data);
        try(var gzip=new GZIPOutputStream(Files.newOutputStream(file))){gzip.write(NbtCodec.writeNamed(new Named(raw.name(),new CompoundTag(envelope))));}
        return data;
    }
    private static StockWorldGeneration generator(CompoundTag settings)throws IOException{
        return StockWorldGeneration.open(settings,DIM,SurfaceAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SURFACE_ASSETS")))),
                CarverAssets.open(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_CARVER_ASSETS")))),
                Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_FEATURE_FACTS"))),null);
    }
    /** Real ordinary stock lighting admission first, then retain the exact
     * current physical old FULL sources for the native complete parser.
     * STALE's later physical LastUpdate drift is included in the witness. */
    private static void prepare(Path target)throws Exception{
        var root=Files.createTempDirectory("native-held-old-input");
        try{
            SavedWorldStartTest.setUp(root);var settings=settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
            for(int i=0;i<OLD_POS.size();i++)write(folder,body(OLD_POS.get(i),i));
            var generator=generator(settings);
            try(var owner=SavedWorldStart.open(root)){
                var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(1,1,storage,generator,new Immediate(),true,TICKS,()->123L,BOUNDS)){
                    for(var at:List.of(OLD,RELEASED,STALE))check(level.holdPregen(at),"prepare old ticket");level.settleBetweenTicks();
                    for(var at:List.of(OLD,RELEASED,STALE))install(level,at);
                    for(int i=0;i<OLD_POS.size();i++){
                        var at=OLD_POS.get(i);
                        var doc=load(folder,at);
                        if(i==3){doc=with(doc,"LastUpdate",new LongTag(99));write(folder,doc);}
                        byte[] raw=read(folder,at);check(Arrays.equals(raw,doc.bytes()),"physical native input round trip");
                        Files.write(target.resolve("old"+i+".nbt"),raw);
                    }
                }
            }
        }finally{delete(root);}
    }
    private record Native(Map<ChunkPos,byte[]> sources,Map<ChunkPos,CompoundTag> packed,Map<ChunkPos,byte[]> packedBytes,String sha){}
    private static ChunkPos position(ByteBuffer b){return new ChunkPos(b.getInt(),b.getInt());}
    private static byte[] bytes(ByteBuffer b){int n=b.getInt();check(n>0&&n<=b.remaining(),"invalid native witness length");byte[] row=new byte[n];b.get(row);return row;}
    private static Native witness(Path file)throws Exception{
        byte[] raw=Files.readAllBytes(file);String sha=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw));
        check(sha.equals("ec99436db295a6394694d90c8108dfbf2104617e4ce5913a3716010c4f4f0332"),"native raw source witness digest");
        var b=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN);check(b.getInt()==0x424c4e44&&b.getInt()==4,"native old scheduler source count");
        var sources=new LinkedHashMap<ChunkPos,byte[]>();for(int i=0;i<4;i++)sources.put(position(b),bytes(b));
        check(b.getInt()==4,"native scheduler calculated each old source");var packs=new LinkedHashMap<ChunkPos,CompoundTag>();var packedBytes=new LinkedHashMap<ChunkPos,byte[]>();
        for(int i=0;i<4;i++){
            var at=position(b);byte[] packed=bytes(b);var named=NbtCodec.readNamed(packed,NbtCodec.DEFAULT_LIMITS);
            check(named.name().equals("blending_data")&&named.tag() instanceof CompoundTag,"native PackedRest blending entry");
            check(Arrays.equals(packed,NbtCodec.writeNamed(named)),"native exact packed entry bytes");packs.put(at,(CompoundTag)named.tag());packedBytes.put(at,packed);
        }
        check(!b.hasRemaining()&&sources.keySet().equals(new LinkedHashSet<>(OLD_POS))&&packs.keySet().equals(sources.keySet()),"native complete receipt identities");
        return new Native(sources,packs,packedBytes,sha);
    }
    private static ChunkNbtDocument load(Path folder,ChunkPos at)throws IOException{return ChunkNbtDocument.read(read(folder,at));}
    private static void install(TicketedStockLevel level,ChunkPos at)throws Exception{
        for(int n=0;n<20&&!level.available(at);n++){level.startWork(at,true);level.startWork(at,false);level.settleBetweenTicks();}
        check(level.available(at),"actual stock holder unavailable "+at);
    }
    private static String differing(byte[] a,byte[] b)throws IOException{
        var x=ChunkNbtDocument.read(a).tag().children();var y=ChunkNbtDocument.read(b).tag().children();
        var keys=new TreeSet<>(x.keySet());keys.addAll(y.keySet());keys.removeIf(k->Objects.equals(x.get(k),y.get(k)));return keys.toString();
    }
    private static void ordinary(Path root,Native nativeRows)throws Exception{
        SavedWorldStartTest.setUp(root);var settings=settings(root);var folder=root.resolve("dimensions/minecraft/overworld/region");
        // Real stock generator's entire rank-dependent saved terrain cut.
        // Only NEW is fresh; no unnecessary detached generation elsewhere.
        for(var at:FeatureDependencyPlan.terrainFor(FeatureDependencyPlan.passes(NEW,1)))
            if(!at.equals(NEW)&&!OLD_POS.contains(at))write(folder,body(at,-1));
        var originals=new LinkedHashMap<ChunkPos,byte[]>();
        for(int i=0;i<OLD_POS.size();i++){
            var at=OLD_POS.get(i);var doc=ChunkNbtDocument.read(nativeRows.sources.get(at));
            if(i==3)doc=with(doc,"LastUpdate",new LongTag(123));
            write(folder,doc);originals.put(at,read(folder,at));
            if(i!=3)check(Arrays.equals(originals.get(at),nativeRows.sources.get(at)),"native actual physical source differs "+at);
        }
        var generator=generator(settings);
        byte[] after;
        try(var owner=SavedWorldStart.open(root)){
            var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);
            try(var level=new TicketedStockLevel(1,1,storage,generator,new Immediate(),true,TICKS,()->123L,BOUNDS)){
                for(var at:List.of(OLD,RELEASED,STALE))check(level.holdPregen(at),"existing old holder ticket");level.settleBetweenTicks();
                for(var at:List.of(OLD,RELEASED,STALE))install(level,at);
                for(var at:OLD_POS){byte[] actual=read(folder,at);check(Arrays.equals(originals.get(at),actual),"old physical admission changed "+at+" keys "+differing(originals.get(at),actual));}
                check(!level.available(UNHELD),"read-only old source was unexpectedly held");
                // The generation read sees this newer raw physical body,
                // but the current held old source still has its old receipt.
                write(folder,ChunkNbtDocument.read(nativeRows.sources.get(STALE)));var drift=read(folder,STALE);
                check(Arrays.equals(drift,nativeRows.sources.get(STALE)),"native stale physical source differs");originals.put(STALE,drift);
                check(level.holdPregen(NEW),"existing local fresh ticket");level.settleBetweenTicks();install(level,NEW);
                check(level.full(NEW).orElseThrow().document()!=null,"actual stock new FULL durable generation");
                check(!level.available(UNHELD),"blending receipt requested a read-only old holder");
                for(var at:OLD_POS){byte[] actual=read(folder,at);check(Arrays.equals(originals.get(at),actual),"native blended receipt prematurely wrote old slot "+at+" keys "+differing(originals.get(at),actual));}
                var held=level.full(OLD).orElseThrow();
                check(!((CompoundTag)held.document().tag().children().get("blending_data")).children().containsKey("heights"),"holder's physical receipt was changed before save");
                // Exactly this existing ordinary save authorizes the first
                // mutation. No additional save is triggered by the receipt.
                level.save(OLD,held);var done=load(folder,OLD);
                var expected=nativeRows.packed.get(OLD);var actual=(CompoundTag)done.tag().children().get("blending_data");
                check(actual.equals(expected)&&Arrays.equals(NbtCodec.writeNamed(new Named("blending_data",actual)),nativeRows.packedBytes.get(OLD)),"native actual packed old height entry differs: "+actual+" != "+expected);
                var original=ChunkNbtDocument.read(originals.get(OLD));var oldFields=new LinkedHashMap<>(original.tag().children());var newFields=new LinkedHashMap<>(done.tag().children());
                for(String key:List.of("LastUpdate","blending_data")){oldFields.remove(key);newFields.remove(key);}
                check(oldFields.equals(newFields),"blending cache changed unrelated old body fields");after=done.bytes();
                check(level.unholdPregen(RELEASED)&&level.unholdPregen(STALE),"release exact existing old tickets");level.settleBetweenTicks();
                for(var at:List.of(RELEASED,UNHELD,STALE))check(Arrays.equals(originals.get(at),read(folder,at)),"retired/unheld/stale source written "+at);
            }
        }
        try(var owner=SavedWorldStart.open(root)){
            var storage=owner.openStockChunkStorage(DIM,settings,TICKS,FreshStockLighting::project);var cold=storage.load(OLD).orElseThrow().document();
            check(Arrays.equals(after,cold.bytes()),"native retained old packed cold body differs");
            check(cold.tag().children().get("blending_data").equals(nativeRows.packed.get(OLD)),"cold packed old heights lost");
            for(var at:List.of(RELEASED,UNHELD,STALE))check(Arrays.equals(originals.get(at),read(folder,at)),"cold excluded old slot changed "+at);
        }
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("prepare")){prepare(Path.of(args[1]));return;}
        check(args.length==1,"native Scheduler.blended raw receipt required");var rows=witness(Path.of(args[0]));
        // Independently check all four actual native scheduler receipts and
        // the existing detached Java reduction, including retained heights.
        var sources=new ArrayList<ChunkNbtDocument>();for(var b:rows.sources.values())sources.add(ChunkNbtDocument.read(b));
        var region=new LegacyTerrainBlender.Region(sources,new NoiseTerrain.Level(MIN,SECTIONS*16));region.at(NEW);
        var receipts=region.packedReceipts();check(receipts.size()==4,"native complete old receipt cut");
        for(var receipt:receipts){
            check(receipt.matches(ChunkNbtDocument.read(rows.sources.get(receipt.position()))),"exact old source receipt mismatch");
            check(receipt.packed().equals(rows.packed.get(receipt.position()))&&Arrays.equals(NbtCodec.writeNamed(new Named("blending_data",receipt.packed())),rows.packedBytes.get(receipt.position())),"actual native scheduler packed receipt differs "+receipt.position());
        }
        var root=Files.createTempDirectory("actual-held-native-blend");try{ordinary(root,rows);}finally{delete(root);}
        System.out.printf("actual native Scheduler.blended / PackedRest: four old FULL sources, 64 exact packed f32 height words/entry bytes, actual stock new FULL generation, one existing subsequent old save/cold; three held-retired/unheld/stale raw slots preserved (12 comparisons); SHA-256 %s%n",rows.sha);
    }
}
