package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.GZIPInputStream;

/** Native structure_mobs_for/read_starts_of through real physical FULL holders. */
public final class HeldNaturalStructureReadTest {
    private static final ChunkPos WING=new ChunkPos(0,0),START=new ChunkPos(1,0),
            IRRELEVANT=new ChunkPos(2,0),MIXED=new ChunkPos(0,1),PROTO=new ChunkPos(6,0),
            THIRD=new ChunkPos(3,0),FOURTH=new ChunkPos(4,0),BRICK_MISS=new ChunkPos(1,1);
    private static final String FORT="minecraft:fortress",STRONGHOLD="minecraft:stronghold",BIOME="minecraft:plains";
    private static void eq(Object actual,Object expected){
        if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);
    }
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static CompoundTag start(ChunkPos at,int[] box){
        var piece=new CompoundTag(Map.of("id",new StringTag("NeBCr"),"BB",new IntArrayTag(box),
                "O",new IntTag(0),"GD",new IntTag(0)));
        return new CompoundTag(Map.of("id",new StringTag(FORT),"ChunkX",new IntTag(at.x()),"ChunkZ",new IntTag(at.z()),
                "references",new IntTag(0),"Children",new ListTag(10,List.of(piece))));
    }
    private static ChunkNbtDocument chunk(ChunkPos at,Map<String,Tag> starts,Map<String,Tag> refs,
                                           boolean bricks,boolean full){
        var doc=ChunkNbtDocument.createFull(at,0);
        if(bricks){
            var names=VanillaWorldRegistries.v26_4_1().blockStates();
            var blocks=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,names.size(),names.decode(new StringTag("minecraft:air")));
            blocks.set(5,15,5,names.decode(new StringTag("minecraft:nether_bricks")));
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(RuntimePalette.Kind.BLOCK_STATES,names,blocks));
        }
        var fields=new LinkedHashMap<>(doc.tag().children());
        fields.put("structures",new CompoundTag(Map.of("starts",new CompoundTag(starts),"References",new CompoundTag(refs))));
        fields.put("isLightOn",new ByteTag((byte)1));
        if(!full)fields.put("status",new StringTag("minecraft:structure_starts"));
        return doc.withTag(new CompoundTag(fields));
    }
    private static List<String> cache(TicketedStockLevel level){
        return level.residentReadStatusSlots().reversed().stream().map(s->s.key()+":"+s.status()).toList();
    }
    private static String slot(ChunkPos at,int code){return at.pack()+":"+code;}
    private static void expire(TicketedStockLevel level){
        level.ageTickets(true);level.ageTickets(true);level.clearResidentReadSlots();
    }
    private static void qualifiedGeneration(){
        var cache=new NativeResidentChunkReads();
        var gen=new HashMap<Long,Long>();
        gen.put(WING.pack(),1L);gen.put(START.pack(),2L);
        java.util.function.LongUnaryOperator current=k->gen.getOrDefault(k,0L);
        check(cache.starts(List.of(WING.pack(),START.pack()),current),"complete held generation");
        gen.put(START.pack(),3L);
        var issued=new ArrayList<String>();cache.drainLevels(current,(k,r)->issued.add(k+":"+r));
        eq(issued,List.of(WING.pack()+":44"));
        var before=cache.statusSlots();
        check(!cache.starts(List.of(WING.pack(),PROTO.pack()),current),"partial start set refused");
        eq(cache.statusSlots(),before);
        issued.clear();cache.drainLevels(current,(k,r)->issued.add(k+":"+r));eq(issued,List.of());
    }
    public static void main(String[] args)throws Exception {
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)calcite.test.StandaloneSkip.missing("stock server bundle");
        if(!Arrays.asList(args).contains("--physical-only"))qualifiedGeneration();
        var root=Files.createTempDirectory("held-natural-structure-read");
        try{
            SavedWorldStartTest.setUp(root);
            var region=root.resolve("dimensions/fixture/deep/region");
            var documents=List.of(
                    chunk(WING,Map.of(FORT,start(WING,new int[]{0,60,0,7,70,7})),
                            Map.of(FORT,new LongArrayTag(new long[]{START.pack(),WING.pack()}),
                                    STRONGHOLD,new LongArrayTag(new long[]{IRRELEVANT.pack()})),true,true),
                    chunk(START,Map.of(FORT,start(START,new int[]{18,60,0,31,70,7})),Map.of(),false,true),
                    chunk(IRRELEVANT,Map.of(),Map.of(),false,true),
                    chunk(THIRD,Map.of(FORT,start(THIRD,new int[]{48,60,0,55,70,7})),Map.of(),false,true),
                    chunk(FOURTH,Map.of(FORT,start(FOURTH,new int[]{64,60,0,71,70,7})),Map.of(),false,true),
                    chunk(BRICK_MISS,Map.of(),Map.of(FORT,new LongArrayTag(new long[]{WING.pack(),START.pack(),THIRD.pack(),FOURTH.pack()})),true,true),
                    chunk(MIXED,Map.of(),Map.of(FORT,new LongArrayTag(new long[]{WING.pack(),PROTO.pack()})),false,true),
                    chunk(PROTO,Map.of(FORT,start(PROTO,new int[]{0,60,16,15,70,31})),Map.of(),false,false));
            try(var file=AnvilRegionFile.open(region,0,0,false)){
                for(var doc:documents)doc.writeTo(file,AnvilCompression.DEFLATE,99);
            }
            var names=new SavedChunkTicks.Names(){
                public int id(String s){throw new AssertionError(s);}
                public String name(int i){throw new AssertionError(i);}
            };
            var ticks=new SavedChunkTicks(names,names);
            var settings=StockSpawnSettings.load(Path.of(bundle));
            try(var world=SavedWorldStart.open(root);var stream=new GZIPInputStream(
                    Files.newInputStream(root.resolve("data/minecraft/world_gen_settings.dat")))){
                var config=(CompoundTag)NbtCodec.readNamed(stream.readAllBytes(),NbtCodec.DEFAULT_LIMITS).tag();
                var storage=world.openStockChunkStorage("fixture:deep",(CompoundTag)config.children().get("data"),ticks,FreshStockLighting::project);
                var pool=Executors.newSingleThreadExecutor();
                try(var level=new TicketedStockLevel(1,1,storage,p->{throw new AssertionError("new generation "+p);},
                        pool,false,ticks,()->0L,new SavedChunkFeed.Dimension(0,16,false))){
                    var held=List.of(WING,START,IRRELEVANT,MIXED,THIRD,FOURTH,BRICK_MISS);
                    for(var p:held)check(level.holdPregen(p),"existing fixture hold "+p);
                    level.settleBetweenTicks();
                    for(var p:held){
                        level.startWork(p,true);
                        pool.submit(()->{}).get(10,TimeUnit.SECONDS);
                        level.startWork(p,false);
                        check(level.available(p),"current FULL "+p);
                    }
                    check(!level.available(PROTO),"unheld saved proto");
                    var physical=region.resolve(WING.regionFilename());byte[] before=Files.readAllBytes(physical);
                    var spawn=new LiveNaturalSpawning(new LiveItemPhysics(level,MovementShapeCatalog.builtin(),0,256),null,settings);
                    var normal=new BlockPos(4,64,4);
                    var load=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
                    load.load(normal);check(level.acceptResidentReads(load),"current physical FULL cache seed");
                    var override=settings.structures().get(FORT).get("monster").entries();
                    // Reference order is zero first (LongOpenHashSet); the first start already
                    // matches. Native still asks for START's rank 44, which cannot be elided.
                    eq(spawn.spawnEntries(BIOME,"monster",normal),override);
                    var expected=List.of(slot(WING,0),slot(WING,2),slot(WING,3),slot(START,3));
                    eq(cache(level),expected);
                    eq(spawn.spawnEntries(BIOME,"monster",normal),override);
                    eq(cache(level),expected); // hits never promote other statuses
                    level.settleBetweenTicks();
                    for(int rank:new int[]{33,36,44})check(level.hasReadTicket(WING,rank),"independent native rank "+rank);
                    check(level.hasReadTicket(START,44)&&!level.hasReadTicket(IRRELEVANT,44),"category-specific starts source");
                    expire(level);
                    check(!level.hasReadTicket(WING,44)&&!level.hasReadTicket(START,44),"UNKNOWN expiry");
                    eq(spawn.spawnEntries(BIOME,"monster",new BlockPos(5,64,5)),StockSpawnSettings.FORTRESS_ENEMIES);
                    eq(cache(level),List.of(slot(WING,2),slot(WING,3),slot(START,3)));
                    level.settleBetweenTicks();expire(level);
                    eq(spawn.spawnEntries(BIOME,"creature",normal),settings.entries(BIOME,"creature"));
                    eq(cache(level),List.of(slot(WING,2))); // no override for this category
                    level.settleBetweenTicks();expire(level);
                    // The nether-brick special branch misses after four starts, evicting
                    // its previously cached STRUCTURE_REFERENCES. General override must
                    // read this same reference column again, creating a fresh rank 36.
                    var missingFortress=new BlockPos(21,64,21);
                    eq(level.locationReferences(missingFortress),List.of(FORT));
                    level.settleBetweenTicks();level.ageTickets(true);level.ageTickets(true);
                    eq(cache(level),List.of(slot(BRICK_MISS,2)));
                    check(!level.hasReadTicket(BRICK_MISS,36),"expired ticket while cached status remains");
                    eq(spawn.spawnEntries(BIOME,"monster",missingFortress),settings.entries(BIOME,"monster"));
                    level.settleBetweenTicks();
                    check(level.hasReadTicket(BRICK_MISS,36),"native second reference read after eviction");
                    for(var at:List.of(WING,START,THIRD,FOURTH))check(level.hasReadTicket(at,44),"every source start before fallback");
                    expire(level);
                    // One source is only a saved proto. Geometry still uses the established
                    // disk fallback, but no part of an unproved FULL starts set mints rank44.
                    eq(spawn.spawnEntries(BIOME,"monster",new BlockPos(4,64,20)),override);
                    eq(cache(level),List.of(slot(MIXED,2)));
                    level.settleBetweenTicks();
                    check(!level.hasReadTicket(WING,44)&&!level.hasReadTicket(PROTO,44)&&!level.available(PROTO),
                            "partial/unheld start set did not admit a holder");
                    check(Arrays.equals(before,Files.readAllBytes(physical)),"read tickets did not write Anvil");
                }finally{pool.shutdownNow();}
            }
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("native natural structure reads: two real held fortress starts even after first match, three independent ranks, duplicate hits, category/brick routes, expired and unheld controls; physical Anvil unchanged");
    }
}
