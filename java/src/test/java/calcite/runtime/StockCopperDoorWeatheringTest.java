package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Actual ordinary stock random-tick entry, exact native held local branch
 * receipts, same-column durable pair and cold independent Anvil rows. */
public final class StockCopperDoorWeatheringTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final String DIM="minecraft:overworld";
    private static final int STONE=R.blockStates().decode(new StringTag("minecraft:stone"));
    private static final long[] SEEDS={0,4608,4617,4614,4611,4617};
    private static final List<ChunkPos> COLUMNS=List.of(new ChunkPos(80,90),new ChunkPos(82,90),new ChunkPos(84,90),new ChunkPos(86,90));
    private record Case(int stage,int rotation,int scene,int lower,int upper,int nearby,
                        int targetLower,int targetUpper,long upperSeed,long nextSeed,int writes,BlockPos pos){
        BlockPos high(){return pos.offset(0,1,0);}
        BlockPos neighbor(){return pos.offset(4,0,0);}
    }
    private record Edit(long pos,int state,int flags){}
    private static void require(boolean good,String why){if(!good)throw new AssertionError(why);}
    private static List<Case> cases()throws Exception{
        var out=new ArrayList<Case>();
        try(var in=Objects.requireNonNull(StockCopperDoorWeatheringTest.class.getResourceAsStream("stock-copper-door-weather-native.tsv"))){
            for(var row:new String(in.readAllBytes(),StandardCharsets.US_ASCII).lines().toList()){
                var r=row.split("\\t");int i=out.size();var c=COLUMNS.get(i/24);
                out.add(new Case(Integer.parseInt(r[0]),Integer.parseInt(r[1]),Integer.parseInt(r[2]),
                        Integer.parseInt(r[3]),Integer.parseInt(r[4]),Integer.parseInt(r[5]),Integer.parseInt(r[6]),Integer.parseInt(r[7]),
                        Long.parseLong(r[8]),Long.parseLong(r[9]),Integer.parseInt(r[10]),
                        new BlockPos(c.x()*16+8,-48+(i%24)*12,c.z()*16+8)));
            }
        }
        require(out.size()==96,"complete native branch matrix");return List.copyOf(out);
    }
    private static Path region(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static void seed(Path root,List<Case> cases)throws Exception{
        for(var c:COLUMNS){
            var doc=ChunkNbtDocument.createFull(c,-4);
            var rootFields=new LinkedHashMap<>(doc.tag().children());
            rootFields.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(rootFields));
            var rows=new TreeMap<Integer,RuntimePalette>();
            for(var test:cases)if(test.pos().x()>>4==c.x()){
                for(var entry:Map.of(test.pos(),test.lower(),test.high(),test.upper(),test.pos().offset(0,-1,0),STONE,
                        test.neighbor(),test.nearby()).entrySet()){
                    var p=entry.getKey();rows.computeIfAbsent(p.y()>>4,k->new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,
                            R.blockStates().size(),0)).set(p.x()&15,p.y()&15,p.z()&15,entry.getValue());
                }
            }
            for(var entry:rows.entrySet())doc=doc.withSection(ChunkSectionNbt.create(entry.getKey())
                    .withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),entry.getValue()));
            try(var r=AnvilRegionFile.open(region(root),c.regionX(),c.regionZ(),true)){doc.writeTo(r,AnvilCompression.DEFLATE,1);}
        }
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>stop)throw new AssertionError("held door column did not arrive");Thread.sleep(1);
        }
    }
    private static int saved(ChunkNbtDocument doc,BlockPos pos)throws Exception{
        return doc.section(pos.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates())
                .orElseThrow().get(pos.x()&15,pos.y()&15,pos.z()&15);
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var cases=cases();var assets=Path.of(config);
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-copper-door-weather");
        int changed=0,refused=0;
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);seed(root,cases);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var edits=new ArrayList<Edit>();var liveRef=new AtomicReference<LivePlayWorld>();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,e)->{
                            if(dim.equals(DIM)&&e.block()!=null&&liveRef.get()!=null)
                                edits.add(new Edit(e.block().packedPosition(),e.block().stateId(),liveRef.get().updateFlags()));
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(DIM);var live=owner.liveHooks(DIM).orElseThrow();liveRef.set(live.world());
                    var items=owner.liveItems(DIM).orElseThrow();
                    for(var c:COLUMNS)try(var keep=level.holdSpawn(c)){
                        load(level,c);int initialItems=items.views().size();
                        for(var test:cases)if(test.pos().x()>>4==c.x()){
                            var p=test.pos();var u=test.high();
                            require(live.world().state(p).orElseThrow()==test.lower()&&live.world().state(u).orElseThrow()==test.upper(),
                                    "actual held input "+test);
                            edits.clear();var random=new StockLevelRandom(SEEDS[test.scene()]);
                            live.randomTick(u,random);
                            require(random.snapshot().seed()==test.upperSeed()&&edits.isEmpty(),"upper no draw, "+test);
                            live.randomTick(p,random);
                            require(random.snapshot().seed()==test.nextSeed(),"native RNG order "+test+" "+random.snapshot());
                            require(live.world().state(p).orElseThrow()==test.targetLower()&&live.world().state(u).orElseThrow()==test.targetUpper(),
                                    "native weathered pair "+test);
                            require(edits.size()==test.writes(),"actual publications "+edits+" "+test);
                            if(test.writes()==2){
                                require(edits.get(0).equals(new Edit(p.pack(),test.targetLower(),3))&&
                                        edits.get(1).equals(new Edit(u.pack(),test.targetUpper(),2)),"lower flags3, upper flags2 "+edits);
                                changed++;
                            }else refused++;
                        }
                        require(items.views().size()==initialItems,"weathered door spills no loot");
                    }
                }
            }
            for(var c:COLUMNS)try(var disk=AnvilRegionFile.openReadOnly(region(root),c.regionX(),c.regionZ())){
                var doc=ChunkNbtDocument.read(disk.read(c).orElseThrow());
                for(var test:cases)if(test.pos().x()>>4==c.x()){
                    require(saved(doc,test.pos())==test.targetLower()&&saved(doc,test.high())==test.targetUpper(),"cold actual door pair "+test);
                    require(saved(doc,test.neighbor())==test.nearby()&&saved(doc,test.pos().offset(0,-1,0))==STONE,"neighbor/support preserved "+test);
                }
            }
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native copper door weathering: "+cases.size()+" exact held seeds/pairs, "+changed+" actual weathered pairs, "+refused+" no-change; cold Anvil and lower/upper flags");
    }
}
