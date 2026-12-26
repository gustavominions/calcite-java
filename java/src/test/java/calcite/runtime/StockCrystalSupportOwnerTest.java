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

/** Native crystal support shape updates in actual saved stock chunks. */
public final class StockCrystalSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),
            SLAB=state("stone_slab","type","bottom"),WATER=state("water","level","0");
    private static final String[] KINDS={"small_amethyst_bud","medium_amethyst_bud","large_amethyst_bud","amethyst_cluster","ice_crystal","shelf_mushroom"};
    private record Row(BlockPos p,int plant,Direction facing,boolean wet,int support,boolean retain){}
    private static Row row(int i,int kind,Direction d,boolean wet,int age,int support,boolean retain){
        int plant=kind==5?state(KINDS[kind],"facing",d.name().toLowerCase(Locale.ROOT),"age",""+age):state(KINDS[kind],"facing",d.name().toLowerCase(Locale.ROOT),"waterlogged",Boolean.toString(wet));
        return new Row(at(3+(i%3)*5,3+(i/3)*5),plant,d,wet,support,retain);
    }
    private static final List<Row> ROWS=List.of(row(0,0,Direction.DOWN,false,0,STONE,false),row(1,1,Direction.UP,true,0,STONE,false),
        row(2,2,Direction.NORTH,false,0,STONE,false),row(3,3,Direction.SOUTH,true,0,STONE,false),row(4,4,Direction.WEST,true,0,STONE,false),
        row(5,5,Direction.EAST,false,0,STONE,false),row(6,5,Direction.NORTH,false,1,STONE,false),row(7,0,Direction.EAST,true,0,LEAVES,true),row(8,4,Direction.SOUTH,false,0,STONE,true));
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
        var table=new StringBuilder();
        for(int state=20;state<38;state++)for(var d:Direction.values())for(int b=0;b<5;b++){
            var facing=Direction.values()[(state-20)%6];int support=b==1||b==2&&facing==Direction.DOWN||b==3&&facing==Direction.UP?1:0;
            int next=LiveCrystalSupport.invalid(facing,d,()->support)?0:state;
            table.append(state).append('|').append(d.ordinal()).append('|').append(b).append('|').append(next).append('|').append(state>=26&&state<32?1:0).append('\n');
        }
        check(digest(table.toString()).equals("311750ffdbfaa84a264ee2cde4a6898518696dd233159fb23b969ce9cbcdb08f"),"native cluster/shelf shape rows");
        var types=new TreeSet<String>();int count=0;for(int s=0;s<R.blockStates().size();s++)if(LiveCrystalSupport.handles(s)){count++;types.add(R.blockName(R.blockType(s)));}
        check(types.size()==6,"native exact six owners");
        check(!facts.sturdy(LEAVES,Direction.EAST.ordinal())&&facts.collisionFace(LEAVES,Direction.EAST.ordinal()),"full sturdy is not collision face");
        check(!LiveCrystalSupport.invalid(Direction.UP,Direction.NORTH,()->{throw new AssertionError("unnotified support queried");}),"native only support-side read");
        System.out.println("crystal support native: 540 exact branch rows; "+count+" registered states");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(row.facing.opposite().move(row.p),row.support);}return map;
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
        var temp=Files.createTempDirectory("stock-crystal support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("crystal support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    for(var row:ROWS){
                        var p=row.p;expected(world,p,row.plant);published.clear();pubs.drain();
                        var other=row.facing.move(p);put(world,other,STONE);expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(other,3))),"unnotified support retained "+p);
                        if(row.retain)continue;
                        var support=row.facing.opposite().move(p);published.clear();pubs.drain();put(world,support,AIR);
                        expected(world,p,row.wet?WATER:AIR);
                        check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1,"natural break and event "+p+" "+published);
                    }
                    int shard=StockItemData.id("minecraft:amethyst_shard"),ice=StockItemData.id("minecraft:ice_crystal"),shelf=StockItemData.id("minecraft:shelf_mushroom");
                    check(items.views().size()==4,"four native crystal/shelf loot stacks "+items.views());
                    check(items.views().stream().filter(v->v.stack().item()==shard).mapToInt(v->v.stack().count()).sum()==2,"two bare amethyst shards");
                    check(items.views().stream().filter(v->v.stack().item()==ice).mapToInt(v->v.stack().count()).sum()==1,"one crystal drop");
                    check(items.views().stream().filter(v->v.stack().item()==shelf).mapToInt(v->v.stack().count()).sum()==3,"age-dependent shelf drops");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){var p=row.p;int expected=row.retain?row.plant:row.wet?WATER:AIR;
                    check(palette.get(p.x()&15,p.y()&15,p.z()&15)==expected,"cold crystal support "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"cold wet crystal tick "+p+" "+water);
                    else check(water.isEmpty(),"dry crystal support no water");
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==4,"physical four drops");
            System.out.println("stock crystal support: nine held rows, nine off-side retentions, seven flags3 breaks/events, four fluids at 5 ticks, four loot stacks/six items, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
