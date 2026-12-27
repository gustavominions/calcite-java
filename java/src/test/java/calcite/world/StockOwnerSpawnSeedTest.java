package calcite.world;

import calcite.runtime.TicketedStockChunks;
import calcite.test.StandaloneSkip;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Current per-generator initial stock empty-spawn proof under two independent physical owners. */
public final class StockOwnerSpawnSeedTest {
    private static final String OVER="minecraft:overworld";
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos SAFE_5=new ChunkPos(-2,-3), SAFE_12=new ChunkPos(-4,-4), BOTH=new ChunkPos(0,0),
            SPAWN_5=new ChunkPos(-2,-1),SPAWN_12=new ChunkPos(1,-2);
    private static final List<ChunkPos> POSITIONS=List.of(SAFE_5,SAFE_12,BOTH,SPAWN_5,SPAWN_12);
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static void eq(Object a,Object b,String why){check(Objects.equals(a,b),why+": "+a+" != "+b);}
    private static void bytes(byte[] a,byte[] b,String why){check(Arrays.equals(a,b),why);}
    private static boolean spawned(ChunkPos p){return p.equals(SPAWN_5)||p.equals(SPAWN_12);}
    private static long nativeRows()throws Exception{
        var rows=new ArrayList<String>();
        for(long seed:new long[]{5,12,20261207,-42})for(int x=-4;x<4;x++)for(int z=-4;z<4;z++){
            var r=WorldgenRandom.legacy(0);
            long decoration=r.setDecorationSeed(seed,x*16,z*16);
            float draw=r.nextFloat();
            boolean empty=LegacyProtoCompletion.initialStockSpawnEmpty(seed,new ChunkPos(x,z));
            eq(empty,draw>=.1F,"actual Java empty-spawn guard");
            rows.add(seed+"|"+x+"|"+z+"|"+decoration+"|"+Integer.toUnsignedLong(Float.floatToRawIntBits(draw))+"|"+(empty?1:0));
        }
        try(var fixture=Objects.requireNonNull(StockOwnerSpawnSeedTest.class.getResourceAsStream("/wire/stock-owner-spawn-seed.tsv"))){
            eq(rows,new String(fixture.readAllBytes(),StandardCharsets.US_ASCII).lines().toList(),"native RNG rows");
        }
        check(LegacyProtoCompletion.initialStockSpawnEmpty(5,SAFE_5)
                &&!LegacyProtoCompletion.initialStockSpawnEmpty(12,SAFE_5)
                &&!LegacyProtoCompletion.initialStockSpawnEmpty(5,SAFE_12)
                &&LegacyProtoCompletion.initialStockSpawnEmpty(12,SAFE_12),"discriminating seed pair");
        return rows.size();
    }
    private static ChunkNbtDocument proto(ChunkPos pos){
        var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
        var plains=new RuntimePalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes().size(),REG.biomes().decode(new StringTag("minecraft:plains")));
        int stone=REG.blockStates().decode(new StringTag("minecraft:stone"));
        for(int x=0;x<16;x++)for(int z=0;z<16;z++)blocks.set(x,15,z,stone);
        var section=ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates(),blocks)
                .withPalette(RuntimePalette.Kind.NOISE_BIOMES,REG.biomes(),plains);
        var doc=ChunkNbtDocument.createFull(pos,-4).withSection(section);
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("status",new StringTag(spawned(pos)?"minecraft:spawn":"minecraft:light"));
        fields.put("isLightOn",new ByteTag((byte)1));fields.put("entities",new ListTag(0,List.of()));
        fields.put("fixture",new StringTag("same body for both source owners"));
        return doc.withTag(new CompoundTag(fields));
    }
    private static Path region(Path world){return world.resolve("dimensions/minecraft/overworld/region");}
    private static ChunkNbtDocument read(Path world,ChunkPos at)throws Exception {
        try(var file=AnvilRegionFile.openReadOnly(region(world),at.regionX(),at.regionZ())){
            return ChunkNbtDocument.readFrom(file,at).orElseThrow();
        }
    }
    private static void prepare(Path world,Path assets,long seed)throws Exception{
        StockWorldInitializer.createFlat(world,assets,seed);
        var file=world.resolve("data/minecraft/world_gen_settings.dat");var image=WorldTimeFiles.Image.capture(file);
        var prior=(CompoundTag)((CompoundTag)WorldTimeFiles.document(image).tag()).children().get("data");
        var fields=new LinkedHashMap<>(prior.children());var dims=new LinkedHashMap<>(((CompoundTag)fields.get("dimensions")).children());
        dims.put(OVER,new CompoundTag(Map.of("type",new StringTag(OVER),"generator",new CompoundTag(Map.of(
                "type",new StringTag("minecraft:noise"),"settings",new StringTag(OVER),"biome_source",
                new CompoundTag(Map.of("type",new StringTag("minecraft:fixed"),"biome",new StringTag("minecraft:plains"))))))));
        fields.put("dimensions",new CompoundTag(dims));fields.put("generate_structures",new ByteTag((byte)0));
        fields.put("seed",new LongTag(seed));WorldTimeFiles.writeSavedData(image,new CompoundTag(fields),ignored->{});
        Files.createDirectories(region(world));
        for(var pos:POSITIONS)try(var chunk=AnvilRegionFile.open(region(world),pos.regionX(),pos.regionZ(),false)){
            proto(pos).writeTo(chunk,AnvilCompression.DEFLATE,1);
        }
    }
    private static boolean permitted(long seed,ChunkPos pos){return spawned(pos)||LegacyProtoCompletion.initialStockSpawnEmpty(seed,pos);}
    private static void crossSettings(SavedWorldStart owner,StockWorldGeneration wrong)throws Exception{
        try{owner.openStockChunkStorage(OVER,wrong.settings(),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
            throw new AssertionError("foreign generator settings admitted");
        }catch(IOException expected){check(expected.getMessage().contains("stock generation settings differ"),"unexpected cross-world refusal "+expected);}
    }
    private static void probe(TicketedStockChunks.Storage storage,Path path,long seed,ChunkPos pos)throws Exception{
        var before=read(path,pos).bytes();
        var border=storage.borderProbe().orElseThrow().inspect(pos);
        if(permitted(seed,pos)){
            if(spawned(pos))check(border instanceof TicketedStockChunks.SavedSpawn,"actual SPAWN-stage border "+seed+" "+pos);
            else check(border instanceof TicketedStockChunks.SavedDecoration,"actual LIGHT-stage empty proof "+seed+" "+pos+" "+border);
            bytes(((TicketedStockChunks.SavedBorder)border).document().bytes(),before,"border unchanged");
        }else eq(border,TicketedStockChunks.BorderSlot.OCCUPIED,"actual positive draw remains occupied "+seed+" "+pos);
        bytes(read(path,pos).bytes(),before,"read-only probe");
    }
    private static void finish(TicketedStockChunks.Storage storage,StockWorldGeneration generator,Path path,long seed,ChunkPos pos)throws Exception{
        var before=read(path,pos);
        if(permitted(seed,pos)){
            var loaded=storage.readForTicket(pos,new AtomicBoolean(true),generator,null);
            check(loaded instanceof TicketedStockChunks.SavedRead.Loaded,"actual ready LIGHT/SPAWN promotes without generation");
            var body=((TicketedStockChunks.SavedRead.Loaded)loaded).body().orElseThrow();
            var expected=LegacyProtoCompletion.promote(before,LegacyProtoCompletion.initialStockSpawnEmpty(seed,pos),false,
                    new SavedChunkFeed.Dimension(-64,24,true)).orElseThrow();
            bytes(body.document().bytes(),expected.bytes(),"native-style direct promotion");
            bytes(read(path,pos).bytes(),expected.bytes(),"actual physical promotion");
        }else{
            try{
                var unsupported=storage.readForTicket(pos,new AtomicBoolean(true),generator,null);
                throw new AssertionError("nonempty possible initial mob step admitted "+seed+" "+pos+" "+unsupported);
            }catch(IOException|UnsupportedOperationException expected){
                bytes(read(path,pos).bytes(),before.bytes(),"positive native draw refused without replacing body");
            }
        }
    }
    private static void cold(Path path,long seed)throws Exception{
        try(var save=SavedWorldStart.open(path)){
            for(var at:POSITIONS){
                var before=proto(at);var actual=read(path,at);
                var expected=permitted(seed,at)?LegacyProtoCompletion.promote(before,
                        LegacyProtoCompletion.initialStockSpawnEmpty(seed,at),false,new SavedChunkFeed.Dimension(-64,24,true)).orElseThrow():before;
                bytes(actual.bytes(),expected.bytes(),"independent cold exact source "+seed+" "+at);
                check(VoidChunkFrontier.read(path.resolve("dimensions/minecraft/overworld/entities"),at).isEmpty(),"no fabricated spawn sidecar");
            }
        }
    }
    public static void main(String[] args)throws Exception{
        long rows=nativeRows();
        String path=System.getenv("CALCITE_TEST_PLAY_ASSETS");if(path==null){StandaloneSkip.missing("stock play assets");return;}
        Path assets=Path.of(path),tmp=Files.createTempDirectory("stock-owner-spawn-seeds");
        try{
            var surface=SurfaceAssets.open(assets.resolve("surface.json.gz"));
            var carvers=CarverAssets.open(assets.resolve("carvers.json.gz"));
            Path a=tmp.resolve("seed5"),b=tmp.resolve("seed12");
            prepare(a,assets,5);prepare(b,assets,12);
            try(var one=SavedWorldStart.open(a);var two=SavedWorldStart.open(b)){
                var ga=one.stockGeneration(OVER,surface,carvers,assets.resolve("features.gz"),null);
                var gb=two.stockGeneration(OVER,surface,carvers,assets.resolve("features.gz"),null);
                eq(ga.seed(),5L,"real owner seed");eq(gb.seed(),12L,"real owner seed");
                crossSettings(one,gb);crossSettings(two,ga);
                var sa=one.openStockChunkStorage(OVER,ga.settings(),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                var sb=two.openStockChunkStorage(OVER,gb.settings(),SavedChunkTicks.stockOwner(),FreshStockLighting::project);
                for(var p:POSITIONS){bytes(read(a,p).bytes(),read(b,p).bytes(),"identical physical source body");probe(sa,a,5,p);probe(sb,b,12,p);}
                for(var p:POSITIONS){finish(sb,gb,b,12,p);finish(sa,ga,a,5,p);}
            }
            cold(a,5);cold(b,12);
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("stock source seed audit: "+rows+" native exact seed/draw rows, two simultaneous physical settings owners5/12, ten read-only border cuts, eight exact FULL promotions/two positive-draw refusals, independent cold; no initial mobs fabricated");
    }
}
