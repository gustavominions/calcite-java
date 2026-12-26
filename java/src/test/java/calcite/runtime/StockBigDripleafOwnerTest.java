package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.FlowingFluid.Direction;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native big dripleaf shape updates in actual saved stock chunks. */
public final class StockBigDripleafOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),DIRT=state("dirt"),WATER=state("water","level","0");
    private static final String[] FACES={"north","south","east","west"},TILTS={"none","unstable","partial","full"};
    private static final BlockPos A=at(3,3),B=at(8,3),C=at(13,3),D=at(3,8),E=at(8,8),F=at(13,8),G=at(3,13);
    private static final int LEAF=leaf(0,0,false),WET_LEAF=leaf(2,3,true),STEM=stem(0,false),WET_STEM=stem(2,true);
    private static final int KIND=state("big_dripleaf_stem");
    private static int leaf(int face,int tilt,boolean wet){return state("big_dripleaf","facing",FACES[face],"waterlogged",Boolean.toString(wet),"tilt",TILTS[tilt]);}
    private static int stem(int face,boolean wet){return state("big_dripleaf_stem","facing",FACES[face],"waterlogged",Boolean.toString(wet));}
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,68,COLUMN.z()*16+z);}
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
    private static BlockPos north(BlockPos p){return p.offset(0,0,-1);}
    private static BlockPos east(BlockPos p){return p.offset(1,0,0);}
    private static BlockPos west(BlockPos p){return p.offset(-1,0,0);}
    private static BlockPos south(BlockPos p){return p.offset(0,0,1);}
    private static void check(boolean b,String why){if(!b)throw new AssertionError(why);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"edit "+p);
    }
    private static void expected(LivePlayWorld world,BlockPos p,int s){
        int got=world.state(p).orElseThrow();check(got==s,"state "+p+": "+R.commandText(got)+" != "+R.commandText(s));
    }
    private static long events(List<LiveBlockPublications.Packet> packets,BlockPos pos,int old){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,old,false);
        return packets.stream().filter(p->Arrays.equals(p.body(),wanted)).count();
    }
    private static String digest(String s)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }
    private static void matrix(StockFluidFacts facts)throws Exception{
        var table=new StringBuilder();var states=new HashSet<Integer>();int[] belowCodes={0,1,2,100,200},below={AIR,DIRT,STONE,LEAF,STEM};
        int[] aboveCodes={0,2,100,200},above={AIR,STONE,LEAF,STEM};
        for(int i=0;i<40;i++){
            int code=i<32?100+i:200+i-32;int plant=i<32?leaf((i%8)/2,i/8,i%2==1):stem((i-32)/2,i%2==1);states.add(plant);
            for(var d:Direction.values())for(int b=0;b<below.length;b++)for(int a=0;a<above.length;a++){
                final int down=below[b],up=above[a];int survives=LiveBigDripleaf.survives(plant,()->down,()->up);
                boolean wet=facts.fluid(plant)==1,stem=LiveBigDripleaf.stem(plant);int next=code,water=wet?1:0,tick=0;
                if(!stem&&d==Direction.DOWN&&survives==0){next=0;water=0;}
                else if(!stem&&d==Direction.UP&&LiveBigDripleaf.leaf(up)){int converted=LiveBigDripleaf.stemFor(plant);check(converted==stem((i%8)/2,i%2==1),"exact facing/water copied, tilt dropped");next=200+i%8;}
                else if(stem&&(d==Direction.DOWN||d==Direction.UP)&&survives==0)tick=1;
                table.append(code).append('|').append(d.ordinal()).append('|').append(belowCodes[b]).append('|').append(aboveCodes[a]).append('|').append(next).append('|').append(water).append('|').append(tick).append('\n');
            }
        }
        check(digest(table.toString()).equals("6d1cf365264029722711e564854ccca64f6cef129fc8c7467e9d92241d92af51"),"4800 native dripleaf rows");
        int count=0;var tags=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++){
            if(LiveBigDripleaf.handles(s)){count++;check(states.contains(s),"all registered states");}
            if(LiveBigDripleaf.supports(s))tags.add(R.blockName(R.blockType(s)));
        }
        check(count==40&&tags.size()==11,"native drill states and tag membership");
        check(LiveBigDripleaf.survives(STEM,()->DIRT,()->-1)==-1,"unknown stem support doesn't destroy");
        System.out.println("big dripleaf native: 4800 exact source rows; 40 stock states; 11 support types");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        map.put(A,LEAF);map.put(down(A),DIRT);
        map.put(B,WET_LEAF);map.put(down(B),DIRT);
        map.put(C,LEAF);map.put(down(C),STONE);
        map.put(D,WET_LEAF);map.put(down(D),STONE);
        map.put(E,STEM);map.put(down(E),DIRT);map.put(up(E),LEAF);
        map.put(F,STEM);map.put(down(F),DIRT);
        map.put(G,STEM);map.put(down(G),DIRT);map.put(up(G),STEM);map.put(up(up(G)),LEAF);
        return map;
    }
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        if(c.equals(COLUMN))for(var row:initial().entrySet()){
            var p=row.getKey();palette.set(p.x()&15,p.y()&15,p.z()&15,row.getValue());
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,c.regionX(),c.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-big dripleaf-support");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));
            for(int dx=-2;dx<=2;dx++)for(int dz=-2;dz<=2;dz++)fixture(region,new ChunkPos(COLUMN.x()+dx,COLUMN.z()+dz));
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var published=new ArrayList<Edit>();var worldRef=new LivePlayWorld[1];
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(
                        Path.class,PinnedVanillaRegistrySnapshot.class,LiveBlockPublications.class,
                        java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{
                            if(edit.block()!=null&&worldRef[0]!=null){var p=calcite.world.BlockPos.unpack(edit.block().packedPosition());published.add(new Edit(new BlockPos(p.x(),p.y(),p.z()),worldRef[0].updateFlags()));}
                        },(java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);owner.bindFunctionRunner(ignored->{});
                    owner.stockGameRules().set("spawn_mobs",0);owner.stockGameRules().set("random_tick_speed",0);
                    var level=owner.level(WORLD);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COLUMN,new Ticket(Type.FORCED,31))));
                    level.settleBetweenTicks();
                    for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COLUMN.x())<=2&&Math.abs(p.z()-COLUMN.z())<=2).toList()){
                        long stop=System.nanoTime()+15_000_000_000L;
                        while(!level.available(p)){level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>stop)throw new AssertionError("big dripleaf chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    published.clear();pubs.drain();put(world,up(A),LEAF);expected(world,A,STEM);expected(world,up(A),LEAF);
                    check(published.equals(List.of(new Edit(up(A),3),new Edit(A,2))),"native leaf-to-stem shape conversion "+published);
                    published.clear();put(world,up(B),LEAF);expected(world,B,WET_STEM);expected(world,up(B),LEAF);
                    check(published.equals(List.of(new Edit(up(B),3),new Edit(B,2))),"wet tilted leaf drops tilt, copies facing/water");
                    published.clear();put(world,east(C),STONE);expected(world,C,LEAF);check(published.equals(List.of(new Edit(east(C),3))),"invalid leaf lateral support not queried");
                    published.clear();pubs.drain();put(world,down(C),AIR);expected(world,C,AIR);check(published.equals(List.of(new Edit(down(C),3),new Edit(C,3)))&&events(pubs.drain(),C,LEAF)==1,"dry support loss immediate");
                    published.clear();pubs.drain();put(world,down(D),AIR);expected(world,D,WATER);check(published.equals(List.of(new Edit(down(D),3),new Edit(D,3)))&&events(pubs.drain(),D,WET_LEAF)==1,"wet leaf support loss restores water");
                    put(world,down(E),AIR);expected(world,E,STEM);check(world.hasBlockTick(KIND,E),"unsupported stem queues 1 tick");
                    put(world,east(F),STONE);expected(world,F,STEM);check(!world.hasBlockTick(KIND,F),"invalid stem lateral no queue");
                    put(world,up(F),STONE);check(world.hasBlockTick(KIND,F),"vertical invalid stem queued");
                    put(world,up(F),LEAF);expected(world,F,STEM);
                    put(world,up(up(G)),AIR);check(world.hasBlockTick(KIND,up(G))&&!world.hasBlockTick(KIND,G),"only upper invalid stem queued");
                    check(items.views().size()==2,"only immediate leaf loot before ticks");
                    published.clear();pubs.drain();owner.tick();expected(world,E,AIR);expected(world,up(E),AIR);expected(world,F,STEM);expected(world,up(G),AIR);expected(world,G,STEM);
                    var first=pubs.drain();check(events(first,E,STEM)==1&&events(first,up(E),LEAF)==1&&events(first,up(G),STEM)==1,"stem destruction and immediate leaf loss");
                    check(world.hasBlockTick(KIND,G)&&!world.hasBlockTick(KIND,F),"one-stem-per-tick cascade, restored support rescues");
                    owner.tick();expected(world,G,AIR);check(events(pubs.drain(),G,STEM)==1,"next stem cascade tick");
                    int item=StockItemData.id("minecraft:big_dripleaf");check(items.views().size()==6&&items.views().stream().allMatch(v->v.stack().item()==item&&v.stack().count()==1),"native six leaf/stem drops "+items.views());
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var expected=Map.ofEntries(Map.entry(A,STEM),Map.entry(up(A),LEAF),Map.entry(B,WET_STEM),Map.entry(up(B),LEAF),Map.entry(C,AIR),Map.entry(D,WATER),Map.entry(E,AIR),Map.entry(up(E),AIR),Map.entry(F,STEM),Map.entry(up(F),LEAF),Map.entry(G,AIR),Map.entry(up(G),AIR),Map.entry(up(up(G)),AIR));
                for(var row:expected.entrySet()){var p=row.getKey();check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.getValue(),"cold dripleaf "+p);}
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());var wet=ticks.fluids().stream().filter(t->t.position().equals(B)).toList();
                check(wet.size()==1&&wet.getFirst().kind()==1&&wet.getFirst().delay()==3,"wet shape tick retained after two ticks "+wet);

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==6,"physical six dripleaf drops");
            System.out.println("stock big dripleaf: 2 ordered shape conversions, 6 native breaks/events, 1 rescued and 2-step stem cascade, six physical drops, water restoration and retained tick, 13 cold rows");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
