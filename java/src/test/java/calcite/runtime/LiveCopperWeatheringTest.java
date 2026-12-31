package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** CAL-326: exact float gates, cross-family age counts, actual random tick owner and Anvil. */
public final class LiveCopperWeatheringTest {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final ChunkPos COLUMN=new ChunkPos(80,90),WEST=new ChunkPos(79,90);
    private static final String WORLD="minecraft:overworld";
    private static final float GATE=.05688889f;
    private static final int AIR=state("air"),STONE=state("stone"),COPPER=state("copper_block"),
            EXPOSED=state("exposed_copper"),WEATHERED=state("weathered_copper"),OXIDIZED=state("oxidized_copper");
    private static final String[] PREFIX={"","exposed_","weathered_","oxidized_"};
    private static final List<String> ORDINARY=List.of("copper_block","cut_copper","chiseled_copper","cut_copper_stairs",
            "cut_copper_slab","copper_bars","copper_chain","copper_lantern","copper_trapdoor","copper_grate",
            "copper_bulb","lightning_rod");
    private static final List<String> DEFERRED=List.of("copper_door","copper_chest","copper_golem_statue");
    private record Family(String base,Map<String,String> props){}
    private static final List<Family> FAMILIES=List.of(
            new Family("copper_block",Map.of()),new Family("cut_copper",Map.of()),new Family("chiseled_copper",Map.of()),
            new Family("cut_copper_stairs",Map.of("facing","east","half","top")),
            new Family("cut_copper_slab",Map.of("type","top","waterlogged","true")),
            new Family("copper_bars",Map.of("waterlogged","true")),
            new Family("copper_chain",Map.of("axis","x")),
            new Family("copper_lantern",Map.of("hanging","true")),
            new Family("copper_trapdoor",Map.of("facing","east","half","top","open","true")),
            new Family("copper_grate",Map.of("waterlogged","true")),
            new Family("copper_bulb",Map.of("lit","true")),
            new Family("lightning_rod",Map.of("facing","east")));
    private static BlockPos at(int x,int y,int z){return new BlockPos(COLUMN.x()*16+x,y,COLUMN.z()*16+z);}
    private static BlockPos center(int i){return at(8,-48+24*i,8);}
    private static final BlockPos PROBE=at(8,280,8),BOTTOM=at(8,-64,8),TOP=at(8,319,8),EDGE=at(0,300,8);
    private static final List<BlockPos> OTHERS=List.of(at(12,240,8),at(12,250,8),at(12,260,8));
    private static int state(String name){return state(name,Map.of());}
    private static int state(String name,Map<String,String> props){
        var fields=new LinkedHashMap<String,Tag>();props.forEach((key,value)->fields.put(key,new StringTag(value)));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(fields))));
    }
    private static String name(String base,int stage){return PREFIX[stage]+(stage>0&&base.equals("copper_block")?"copper":base);}
    private static int state(Family family,int stage){return state(name(family.base,stage),family.props);}
    private static final class Tape extends Random {
        final float[] draws;int at;
        Tape(float... draws){this.draws=draws;}
        @Override public float nextFloat(){if(at==draws.length)throw new AssertionError("extra weathering RNG draw");return draws[at++];}
        @Override protected int next(int bits){throw new AssertionError("wrong weathering RNG draw");}
        void end(){assert at==draws.length:at+"/"+draws.length;}
    }
    private static void tables(){
        var lookup=new HashMap<String,Integer>();
        var ages=new HashMap<String,Integer>();
        var targets=new HashMap<String,String>();
        for(var family:ORDINARY)for(int stage=0;stage<4;stage++){
            String n="minecraft:"+name(family,stage);ages.put(n,stage);
            if(stage<3)targets.put(n,"minecraft:"+name(family,stage+1));
        }
        for(var family:DEFERRED)for(int stage=0;stage<4;stage++)ages.put("minecraft:"+name(family,stage),stage);
        for(int s=0;s<R.blockStates().size();s++)lookup.put(R.commandText(s),s);
        int aged=0,transitions=0;
        for(var row:lookup.entrySet()){
            int id=row.getValue();String text=row.getKey();int b=text.indexOf('[');
            String block=b<0?text:text.substring(0,b),suffix=b<0?"":text.substring(b);
            int age=ages.getOrDefault(block,-1);
            assert LiveCopperWeathering.age(id)==age:text;
            int next=targets.containsKey(block)?Objects.requireNonNull(lookup.get(targets.get(block)+suffix)): -1;
            assert LiveCopperWeathering.next(id)==next:text;
            if(age>=0)aged++;
            if(next>=0){
                transitions++;
                assert ChunkProperties.vanilla26_4_1().ticking(id):text;
                assert !R.hasBlockEntity(id)&&!R.hasBlockEntity(next):text;
            }
        }
        assert aged==1380&&transitions==675:aged+" "+transitions;
        assert LiveCopperWeathering.age(-1)==-1&&LiveCopperWeathering.next(R.blockStates().size())==-1;
        System.out.println("stock copper registry: "+aged+" age states, "+transitions+" exact property transitions");
    }
    private static Path terrain(Path root){return root.resolve("dimensions/minecraft/overworld/region");}
    private static CompoundTag entity(BlockPos p,String kind){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+kind),"x",new IntTag(p.x()),
                "y",new IntTag(p.y()),"z",new IntTag(p.z())));
    }
    private static void seed(Path root,ChunkPos column,Map<BlockPos,Integer> blocks,List<Tag> entities)throws Exception{
        var doc=ChunkNbtDocument.createFull(column,-4);
        var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
        fields.put("block_entities",new ListTag(10,entities));doc=doc.withTag(new CompoundTag(fields));
        var sections=new TreeMap<Integer,RuntimePalette>();
        blocks.forEach((p,s)->sections.computeIfAbsent(p.y()>>4,k->new RuntimePalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),AIR)).set(p.x()&15,p.y()&15,p.z()&15,s));
        for(var row:sections.entrySet())doc=doc.withSection(ChunkSectionNbt.create(row.getKey()).withPalette(
                RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),row.getValue()));
        try(var region=AnvilRegionFile.open(terrain(root),column.regionX(),column.regionZ(),true)){
            doc.writeTo(region,AnvilCompression.DEFLATE,1);
        }
    }
    private static void fixture(Path root)throws Exception{
        var blocks=new LinkedHashMap<BlockPos,Integer>();
        for(int i=0;i<FAMILIES.size();i++){
            var family=FAMILIES.get(i);var p=center(i);blocks.put(p,state(family,0));
            if(family.base.equals("copper_lantern"))blocks.put(p.offset(0,1,0),STONE);
            if(family.base.equals("lightning_rod"))blocks.put(p.offset(-1,0,0),STONE);
        }
        for(var p:List.of(PROBE,BOTTOM,TOP,EDGE))blocks.put(p,COPPER);
        var entities=new ArrayList<Tag>();
        for(int i=0;i<DEFERRED.size();i++){
            var p=OTHERS.get(i);String kind=DEFERRED.get(i);
            blocks.put(p,state(kind));blocks.put(p.offset(-4,0,0),EXPOSED);
            if(i==0)blocks.put(p.offset(0,1,0),state(kind,Map.of("half","upper")));
            else entities.add(entity(p,kind));
        }
        seed(root,COLUMN,blocks,entities);
        seed(root,WEST,Map.of(EDGE.offset(-4,0,0),OXIDIZED),List.of());
    }
    private static void load(TicketedStockLevel level,ChunkPos p)throws Exception{
        long stop=System.nanoTime()+30_000_000_000L;
        while(!level.available(p)){
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);
            if(System.nanoTime()>stop)throw new AssertionError("held copper column did not arrive");
            Thread.sleep(1);
        }
    }
    private static void expected(LivePlayWorld world,BlockPos p,int state){
        int actual=world.state(p).orElseThrow();assert actual==state:p+" "+R.commandText(actual)+" != "+R.commandText(state);
    }
    private static void set(LivePlayWorld world,BlockPos p,int state)throws Exception{
        if(world.state(p).orElseThrow()!=state)assert world.replace(p,state).isPresent():p;
        expected(world,p,state);
    }
    private static void tick(LiveSimulationHooks live,BlockPos p,int expected,float... draws){
        var tape=new Tape(draws);live.randomTick(p,tape);tape.end();expected(live.world(),p,expected);
    }
    private static void verify(LiveSimulationHooks live,TicketedStockLevel level,List<LiveChunkEditor.Edit> edits)throws Exception{
        var world=live.world();
        for(int i=0;i<FAMILIES.size();i++){
            var family=FAMILIES.get(i);var p=center(i);
            for(int stage=0;stage<3;stage++){
                edits.clear();
                tick(live,p,state(family,stage+1),0,0);
                int next=state(family,stage+1);
                assert edits.stream().filter(e->e.block()!=null&&e.block().packedPosition()==p.pack()
                        &&e.block().stateId()==next).count()==1:"published weathering "+family;
                if(family.base.equals("copper_bulb"))assert level.light(p,false)==LightStates.vanilla26_4_1().emission(next);
            }
            edits.clear();tick(live,p,state(family,3));
            assert edits.stream().noneMatch(e->e.block()!=null&&e.block().packedPosition()==p.pack());
        }
        // Exact float comparisons: the two gates are strictly less-than.
        tick(live,PROBE,COPPER,GATE);
        tick(live,PROBE,COPPER,Math.nextDown(GATE),.75f);
        tick(live,PROBE,EXPOSED,Math.nextDown(GATE),Math.nextDown(.75f));
        set(world,PROBE,COPPER);
        var same=PROBE.offset(2,1,1);var older=PROBE.offset(-4,0,0);
        set(world,same,state("cut_copper"));
        tick(live,PROBE,COPPER,0,.1875f);
        tick(live,PROBE,EXPOSED,0,Math.nextDown(.1875f));
        set(world,PROBE,COPPER);set(world,older,state("oxidized_copper_grate"));
        float share=2f/3f,chance=share*share*.75f;
        tick(live,PROBE,COPPER,0,chance);
        tick(live,PROBE,EXPOSED,0,Math.nextDown(chance));
        // Younger within radius 4 aborts before drawing again. Radius 5 and waxed are ignored.
        tick(live,PROBE,EXPOSED,0);
        set(world,same,AIR);set(world,older,AIR);
        var outside=PROBE.offset(2,2,1);set(world,outside,COPPER);
        set(world,same,state("waxed_copper_block"));
        tick(live,PROBE,WEATHERED,0,Math.nextDown(1f));
        set(world,outside,AIR);set(world,same,AIR);
        for(int i=0;i<DEFERRED.size();i++){
            var neighbor=OTHERS.get(i);var p=neighbor.offset(-4,0,0);
            tick(live,p,EXPOSED,0);
            // The invalid door and copper chest remain deferred. A canonical
            // dry statue now has its own natural owner; reject its first draw.
            var prior=world.blockEntity(neighbor);
            if(i==2)tick(live,neighbor,state(DEFERRED.get(i)),GATE);
            else tick(live,neighbor,state(DEFERRED.get(i)));
            assert world.blockEntity(neighbor).equals(prior);
        }
        // Void outside the world height is not missing terrain.
        tick(live,BOTTOM,EXPOSED,0,Math.nextDown(.75f));
        tick(live,TOP,EXPOSED,0,Math.nextDown(.75f));
        assert world.state(EDGE.offset(-1,0,0)).isEmpty():"west column fixture held prematurely";
        tick(live,EDGE,COPPER,0);
        try(var west=level.holdSpawn(WEST)){
            load(level,WEST);
            tick(live,EDGE,EXPOSED,0,Math.nextDown(.75f));
        }
    }
    private static int savedState(ChunkNbtDocument doc,BlockPos p)throws Exception{
        var section=doc.section(p.y()>>4).orElseThrow();
        return section.palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow().get(p.x()&15,p.y()&15,p.z()&15);
    }
    public static void main(String[] args)throws Exception{
        tables();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-copper-weathering");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);fixture(root);
            try(var save=SavedWorldStart.open(root)){
                var pubs=new LiveBlockPublications();var edits=new ArrayList<LiveChunkEditor.Edit>();
                var ctor=Class.forName("calcite.OnlineWorldFactory").getDeclaredConstructor(Path.class,PinnedVanillaRegistrySnapshot.class,
                        LiveBlockPublications.class,java.util.function.BiConsumer.class,java.util.function.BooleanSupplier.class,boolean.class);
                ctor.setAccessible(true);
                var factory=(PreparedCohortService.TicketedWorldFactory)ctor.newInstance(assets,registry,pubs,
                        (java.util.function.BiConsumer<String,LiveChunkEditor.Edit>)(dim,edit)->{if(dim.equals(WORLD))edits.add(edit);},
                        (java.util.function.BooleanSupplier)()->true,true);
                try(var owner=factory.open(save)){
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);
                    var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(COLUMN)){
                        load(level,COLUMN);
                        var items=owner.liveItems(WORLD).orElseThrow();int count=items.views().size();
                        verify(owner.liveHooks(WORLD).orElseThrow(),level,edits);
                        assert items.views().size()==count:"weathering generated loot";
                    }
                }
            }
            try(var region=AnvilRegionFile.openReadOnly(terrain(root),COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.read(region.read(COLUMN).orElseThrow());
                for(int i=0;i<FAMILIES.size();i++)assert savedState(doc,center(i))==state(FAMILIES.get(i),3):FAMILIES.get(i);
                for(int i=0;i<DEFERRED.size();i++){
                    assert savedState(doc,OTHERS.get(i))==state(DEFERRED.get(i));
                    assert savedState(doc,OTHERS.get(i).offset(-4,0,0))==EXPOSED;
                }
                assert savedState(doc,BOTTOM)==EXPOSED&&savedState(doc,TOP)==EXPOSED&&savedState(doc,EDGE)==EXPOSED;
                assert savedState(doc,PROBE)==WEATHERED;
            }
            System.out.println("stock copper weathering: 36 published stages, exact RNG/radius gates, deferred neighbors, unloaded FULL guard, height bounds, Anvil reopen");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
