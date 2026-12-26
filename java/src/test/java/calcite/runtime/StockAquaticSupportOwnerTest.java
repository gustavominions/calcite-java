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
import java.util.function.IntUnaryOperator;

/** Actual saved stock seagrasses and pickles, native support and natural source restoration. */
public final class StockAquaticSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),MAGMA=state("magma_block"),
            LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence"),
            BOTTOM=state("stone_slab","type","bottom"),HONEY=state("honey_block"),
            OTHER=state("oak_trapdoor","waterlogged","false"),WATER=state("water","level","0"),
            GRASS=state("seagrass"),LOWER=state("tall_seagrass","half","lower"),UPPER=state("tall_seagrass","half","upper");
    private record Single(BlockPos p,int plant,int soil,boolean valid,boolean retain,boolean wet,int drops){}
    private static Single grass(int i,int soil,boolean valid){return new Single(at(i),GRASS,soil,valid,false,true,0);}
    private static Single pickle(int i,int count,boolean wet,int soil,boolean valid,boolean retain,int drops){
        return new Single(at(i),state("sea_pickle","pickles",""+count,"waterlogged",""+wet),soil,valid,retain,wet,drops);
    }
    private static final List<Single> SINGLES=List.of(
            grass(0,STONE,true),grass(1,HONEY,true),grass(2,MAGMA,false),grass(3,LEAVES,false),grass(4,FENCE,false),
            pickle(10,3,false,LEAVES,true,false,3),pickle(11,4,true,FENCE,true,false,4),
            pickle(12,2,false,HONEY,true,false,2),pickle(13,1,false,BOTTOM,false,false,0),
            pickle(14,1,true,MAGMA,true,true,0),pickle(15,1,true,BOTTOM,false,false,1));
    private record Pair(BlockPos p,int soil,boolean valid,boolean retain){}
    private static final List<Pair> PAIRS=List.of(new Pair(at(5),STONE,true,false),new Pair(at(6),MAGMA,false,false),
            new Pair(at(7),HONEY,true,true));
    private static final BlockPos ORPHAN_LOWER=at(8),ORPHAN_UPPER=at(9);
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+2+4*(i%4),68,COLUMN.z()*16+2+4*(i/4));}
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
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
        int pd=state("sea_pickle","waterlogged","false"),pw=state("sea_pickle","waterlogged","true");
        int[] ids={AIR,GRASS,LOWER,UPPER,pd,pw,LOWER,STONE,MAGMA,LEAVES,FENCE,BOTTOM,HONEY,OTHER};
        check(!facts.sturdy(LEAVES,1)&&facts.collisionTopAny(LEAVES)&&!facts.sturdy(FENCE,1)&&facts.collisionTopAny(FENCE)
                &&facts.sturdy(HONEY,1)&&!facts.collisionTopAny(HONEY)&&!facts.collisionTopAny(BOTTOM),"native geometry contrasts");
        check(facts.fluid(GRASS)==1&&facts.amount(GRASS)==8&&facts.fluid(LOWER)==1&&facts.amount(LOWER)==8,"fixed aquatic fluid");
        IntUnaryOperator grass=soil->LiveAquaticSupport.grassSupport(R.blockType(soil),()->facts.sturdy(soil,1)?1:0);
        var table=new StringBuilder();
        for(int s=1;s<7;s++)for(var d:Direction.values())for(int neighbor=0;neighbor<14;neighbor++)for(int b=0;b<14;b++){
            int plant=ids[s],below=ids[b];
            boolean invalid=s==1?grass.applyAsInt(below)==0:s==2||s==3||s==6?
                    LiveAquaticSupport.invalidTall(plant,d,ids[neighbor],s!=6,()->below,grass):
                    LiveAquaticSupport.pickleSupport(facts.sturdy(below,1)?1:0,facts.collisionTopAny(below))==0;
            table.append(s).append('|').append(d.ordinal()).append('|').append(neighbor).append('|').append(b).append('|')
                    .append(invalid?0:s).append('|').append(!invalid&&LiveAquaticSupport.waterTick(plant,s==5)?1:0).append('\n');
        }
        check(digest(table.toString()).equals("b88a954b48bd2f6d5d8b60c7c8bbc0be0581721c3d16638322f1c8d15a5be09e"),"native aquatic support matrix");
        var tags=new TreeSet<String>();
        for(int type=0;type<R.blockTypeCount();type++)if(LiveAquaticSupport.grassSupport(type,()->1)==0)tags.add(R.blockName(type));
        check(tags.size()==1&&digest(String.join("\n",tags)+"\n").equals("778ce097d920250e5582bbd5ce00719d3bfa73d754c948d0440cabac84089968"),"native cannot support seagrass tag");
        check(LiveAquaticSupport.invalidTall(LOWER,Direction.UP,AIR,true,()->{throw new AssertionError("counterpart before support");},grass),"native half order");
        int count=0;for(int s=0;s<R.blockStates().size();s++)if(LiveAquaticSupport.handles(s))count++;
        check(count==11,"registered aquatic states "+count);
        System.out.println("stock aquatic native: 7056 exact shape rows, one support exclusion, 11 registered states");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        for(var single:SINGLES){map.put(single.p,single.plant);map.put(down(single.p),single.soil);}
        for(var pair:PAIRS){map.put(pair.p,LOWER);map.put(up(pair.p),UPPER);map.put(down(pair.p),pair.soil);}
        map.put(ORPHAN_LOWER,LOWER);map.put(down(ORPHAN_LOWER),STONE);
        map.put(ORPHAN_UPPER,UPPER);map.put(down(ORPHAN_UPPER),STONE);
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
        var temp=Files.createTempDirectory("stock-aquatic-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("stock chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();int dropped=0,breaks=0;
                    for(var single:SINGLES){
                        var p=single.p;expected(world,p,single.plant);expected(world,down(p),single.soil);
                        // Suppress one dry unsupported pickle; shears-only seagrass all test drops enabled.
                        owner.stockGameRules().set("block_drops",single.plant!=GRASS&&!single.valid&&!single.wet?0:1);
                        pubs.drain();published.clear();var side=p.offset(1,0,0);put(world,side,STONE);
                        if(single.valid){
                            expected(world,p,single.plant);
                            check(published.equals(List.of(new Edit(side,3)))&&events(pubs.drain(),p,single.plant)==0,"valid aquatic support survives lateral");
                            if(single.retain)continue;
                            published.clear();put(world,down(p),AIR);
                            check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3))),"native support loss order "+published);
                        }else check(published.equals(List.of(new Edit(side,3),new Edit(p,3))),"native invalid saved support shape "+published);
                        expected(world,p,single.wet?WATER:AIR);
                        check(events(pubs.drain(),p,single.plant)==1,"exact native break event");breaks++;
                        dropped+=single.drops;
                        check(items.views().stream().mapToInt(v->v.stack().count()).sum()==dropped,"native pickle count and no shear drops");
                    }
                    owner.stockGameRules().set("block_drops",1);
                    for(var pair:PAIRS){
                        var p=pair.p;var u=up(p);expected(world,p,LOWER);expected(world,u,UPPER);
                        pubs.drain();published.clear();var side=p.offset(1,0,0);put(world,side,STONE);
                        if(pair.valid){
                            expected(world,p,LOWER);expected(world,u,UPPER);
                            var upperSide=u.offset(1,0,0);put(world,upperSide,STONE);
                            check(published.equals(List.of(new Edit(side,3),new Edit(upperSide,3))),"valid tall seagrass pair retained");
                            if(pair.retain)continue;
                            published.clear();put(world,down(p),AIR);
                            check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3),new Edit(u,3))),"native tall pair support loss");
                        }else check(published.equals(List.of(new Edit(side,3),new Edit(p,3),new Edit(u,3))),"invalid tall magma support");
                        expected(world,p,WATER);expected(world,u,WATER);
                        var effects=pubs.drain();check(events(effects,p,LOWER)==1&&events(effects,u,UPPER)==1,"two native tall break events");breaks+=2;
                    }
                    pubs.drain();
                    put(world,ORPHAN_LOWER.offset(1,0,0),STONE);expected(world,ORPHAN_LOWER,LOWER);
                    check(events(pubs.drain(),ORPHAN_LOWER,LOWER)==0,"retained orphan lower lateral");
                    put(world,up(ORPHAN_LOWER),STONE);expected(world,ORPHAN_LOWER,WATER);
                    check(events(pubs.drain(),ORPHAN_LOWER,LOWER)==1,"orphan lower facing update");breaks++;
                    put(world,ORPHAN_UPPER.offset(1,0,0),STONE);expected(world,ORPHAN_UPPER,WATER);
                    check(events(pubs.drain(),ORPHAN_UPPER,UPPER)==1,"orphan upper support loss");breaks++;
                    int item=StockItemData.id("minecraft:sea_pickle");
                    check(breaks==16&&items.views().size()==4&&items.views().stream().allMatch(v->v.stack().item()==item)
                            &&items.views().stream().mapToInt(v->v.stack().count()).sum()==10,"physical native 16 breaks and ten pickle items");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                var expected=new HashMap<BlockPos,Integer>();var queued=new HashSet<BlockPos>();
                for(var single:SINGLES){
                    expected.put(single.p,single.retain?single.plant:single.wet?WATER:AIR);
                    if(single.wet)queued.add(single.p);
                }
                for(var pair:PAIRS){
                    expected.put(pair.p,pair.retain?LOWER:WATER);expected.put(up(pair.p),pair.retain?UPPER:WATER);
                    if(!pair.retain){queued.add(pair.p);queued.add(up(pair.p));}
                }
                expected.put(ORPHAN_LOWER,WATER);expected.put(ORPHAN_UPPER,WATER);queued.add(ORPHAN_LOWER);queued.add(ORPHAN_UPPER);
                for(var row:expected.entrySet()){
                    var p=row.getKey();check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.getValue(),"cold aquatic state "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(queued.contains(p))check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"physical fluid tick "+p+" "+water);
                    else check(water.isEmpty(),"dry or retained tall seagrass must not queue fluid "+p+" "+water);
                }
                check(expected.size()==19&&queued.size()==14,"native final row/queue count");
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==4,"physical four pickle drop entities");
            System.out.println("stock aquatic support: 19 saved rows, 16 natural break events, 14 pending water ticks5, retained tall seagrass no separate shape queue, four pickle stacks/ten items, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
