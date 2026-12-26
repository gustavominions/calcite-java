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

/** Actual saved spore blossoms and hanging roots, native upward-only shape checks. */
public final class StockCeilingPlantsOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),FENCE=state("oak_fence"),LEAVES=state("oak_leaves","persistent","true"),
            GATE=state("oak_fence_gate"),HONEY=state("honey_block"),TOP_SLAB=state("stone_slab","type","top","waterlogged","false"),
            SPORE=state("spore_blossom"),ROOTS=state("hanging_roots","waterlogged","false"),
            WET=state("hanging_roots","waterlogged","true"),WATER=state("water","level","0");
    private record Row(BlockPos p,int plant,int support,boolean lateral,boolean remove,boolean drops){
        int result(){return remove?(plant==WET?WATER:AIR):plant;}
    }
    private static Row row(int i,int plant,int support,boolean lateral,boolean remove,boolean drops){
        return new Row(new BlockPos(COLUMN.x()*16+2+4*(i%4),68,COLUMN.z()*16+2+4*(i/4)),plant,support,lateral,remove,drops);
    }
    private static final List<Row> ROWS=List.of(
            row(0,SPORE,STONE,true,true,true),row(1,SPORE,FENCE,true,true,true),row(2,SPORE,HONEY,true,true,true),
            row(3,SPORE,LEAVES,true,true,true),row(4,SPORE,GATE,true,true,false),row(5,SPORE,TOP_SLAB,true,true,true),
            row(6,ROOTS,STONE,true,true,false),row(7,ROOTS,LEAVES,true,true,false),
            row(8,WET,HONEY,true,true,false),row(9,WET,FENCE,true,true,false),
            row(10,WET,TOP_SLAB,false,true,false),row(11,WET,STONE,true,false,false),
            row(12,ROOTS,FENCE,true,true,false));
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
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
        int[] ceilings={AIR,STONE,FENCE,LEAVES,GATE,HONEY,TOP_SLAB,GATE};
        check(facts.centerSupport(FENCE,0)&&!facts.sturdy(FENCE,0)&&!facts.centerSupport(LEAVES,0)
                &&!facts.sturdy(LEAVES,0)&&facts.collisionFace(LEAVES,0)
                &&facts.sturdy(HONEY,0)&&!facts.collisionFace(HONEY,0),"native ceiling geometry contrasts");
        var table=new StringBuilder();
        for(int state=20;state<24;state++)for(var d:Direction.values())for(int a=0;a<ceilings.length;a++){
            int above=ceilings[a];boolean roots=state>=22,wet=state==21||state==23;
            boolean center=a==7||facts.centerSupport(above,0);
            int decision=LiveCeilingPlants.decision(roots,d,wet,()->roots?(facts.sturdy(above,0)?1:0):
                    LiveCeilingPlants.sporeSupport(R.blockType(above),wet,()->center?1:0));
            table.append(state).append('|').append(d.ordinal()).append('|').append(a).append('|')
                    .append(decision==LiveCeilingPlants.REMOVE?0:state).append('|')
                    .append(decision==LiveCeilingPlants.WATER_TICK?1:0).append('\n');
        }
        check(digest(table.toString()).equals("e7250cb3d9f189ef2c02e386e719912afcafb34fd4de1081e78e8fa69c9776b4"),"native ceiling matrix");
        var tags=new TreeSet<String>();
        for(int type=0;type<R.blockTypeCount();type++)
            if(LiveCeilingPlants.sporeSupport(type,false,()->1)==0)tags.add(R.blockName(type));
        check(tags.size()==13&&digest(String.join("\n",tags)+"\n").equals("4a05bb9637388bfaac97fd0d66c0547901b88305b105d71900bf6ece011031ba"),"native unstable bottom center");
        check(LiveCeilingPlants.sporeSupport(R.blockType(GATE),false,()->{throw new AssertionError("native gate exclusion first");})==0,"gate excluded");
        check(LiveCeilingPlants.decision(true,Direction.NORTH,true,()->{throw new AssertionError("native lateral skips support");})==LiveCeilingPlants.WATER_TICK,"lateral wet roots schedule");
        System.out.println("stock ceiling plants: 192 exact native predicate rows, 13 unstable center entries");
    }
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        if(c.equals(COLUMN))for(var row:ROWS){
            var p=row.p;palette.set(p.x()&15,p.y()&15,p.z()&15,row.plant);palette.set(p.x()&15,(p.y()+1)&15,p.z()&15,row.support);
        }
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,c.regionX(),c.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-ceiling-plants");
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
                            if(System.nanoTime()>stop)throw new AssertionError("stock column load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();int dropped=0;
                    for(var row:ROWS){
                        var p=row.p;expected(world,p,row.plant);expected(world,up(p),row.support);
                        // Shear-only roots always test with drops enabled; one spore uses suppression.
                        owner.stockGameRules().set("block_drops",row.plant==SPORE&&!row.drops?0:1);
                        pubs.drain();published.clear();
                        if(row.lateral){
                            var side=p.offset(1,0,0);put(world,side,STONE);expected(world,p,row.plant);
                            check(published.equals(List.of(new Edit(side,3)))&&events(pubs.drain(),p,row.plant)==0,"native lateral ignores even invalid ceiling");
                        }
                        published.clear();put(world,up(p),row.remove?AIR:HONEY);
                        expected(world,p,row.result());
                        var order=row.remove?List.of(new Edit(up(p),3),new Edit(p,3)):List.of(new Edit(up(p),3));
                        check(published.equals(order),"native UP shape order "+published);
                        check(events(pubs.drain(),p,row.plant)==(row.remove?1:0),"native UP break event");
                        if(row.drops)dropped++;
                        check(items.views().size()==dropped,"native spore/roots loot");
                    }
                    check(items.views().size()==5,"five ordinary spore drops, roots need shears");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){
                    var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.result(),"cold ceiling plant "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.plant==WET)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"physical water tick "+p+" "+water);
                    else check(water.isEmpty(),"dry ceiling plant must not queue water "+p);
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==5,"physical five spore drops");
            System.out.println("stock ceiling plants: 13 saved rows, 12 lateral preservations, 12 UP breaks/events, three source-water restorations, four pending water ticks5, five persisted spore drops");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
