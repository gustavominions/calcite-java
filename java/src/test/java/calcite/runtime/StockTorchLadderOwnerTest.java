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

/** Native torch ladder support shape updates in actual saved stock chunks. */
public final class StockTorchLadderOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence"),WATER=state("water","level","0");
    private record Row(BlockPos p,int plant,Direction toward,boolean wet,int support,boolean valid,String item){}
    private static List<Row> rows(){
        var out=new ArrayList<Row>();int n=0;
        for(String name:List.of("torch","soul_torch","copper_torch","redstone_torch"))for(boolean lit:name.equals("redstone_torch")?List.of(false,true):List.of(true)){
            int plant=name.equals("redstone_torch")?state(name,"lit",Boolean.toString(lit)):state(name);
            int support=n%3==0?STONE:n%3==1?FENCE:LEAVES;out.add(new Row(at(n++),plant,Direction.DOWN,false,support,support!=LEAVES,name));
        }
        for(String name:List.of("wall_torch","soul_wall_torch","copper_wall_torch","redstone_wall_torch","ladder"))for(var face:List.of(Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST))for(boolean variant:name.equals("ladder")||name.equals("redstone_wall_torch")?List.of(false,true):List.of(false)){
            boolean wet=name.equals("ladder")&&variant;String f=face.name().toLowerCase(Locale.ROOT);
            int plant=name.equals("ladder")?state(name,"facing",f,"waterlogged",Boolean.toString(wet)):name.equals("redstone_wall_torch")?state(name,"facing",f,"lit",Boolean.toString(variant)):state(name,"facing",f);
            int support=n%3==0?STONE:n%3==1?FENCE:LEAVES;String item=name.equals("ladder")?name:name.replace("wall_","");
            out.add(new Row(at(n++),plant,face.opposite(),wet,support,support==STONE,item));
        }
        return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static BlockPos at(int n){return new BlockPos(COLUMN.x()*16+2+4*(n%4),68+4*(n/16),COLUMN.z()*16+2+4*((n/4)%4));}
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
        for(int state=20;state<37;state++)for(var d:Direction.values())for(int b=0;b<7;b++){
            boolean floor=state==20,wet=state>=33;var toward=floor?Direction.DOWN:Direction.values()[2+(state-21)%4].opposite();
            int support=b==1||floor&&b==2||!floor&&b==3?1:0;int result=LiveTorchLadderSupport.invalid(toward,d,()->support)?0:state;
            table.append(state).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('|').append(wet&&result!=0?1:0).append('\n');
        }
        check(digest(table.toString()).equals("018a5c9f5d6557c7c63c9d544e48cdd0d4dea955a44b608daab5a3ccbd89f276"),"native 714 exact shape rows");
        var states=new HashSet<Integer>();for(var row:ROWS){states.add(row.plant);check((row.toward==Direction.DOWN?facts.centerSupport(row.support,1):facts.sturdy(row.support,row.toward.opposite().ordinal()))==row.valid,"real stock support geometry");}
        int count=0;for(int s=0;s<R.blockStates().size();s++)if(LiveTorchLadderSupport.handles(s)){count++;check(states.contains(s),"exact native variant state");}
        check(count==33&&states.size()==33,"all 33 native torch and ladder states");
        System.out.println("stock torch ladder: 714 exact native rows, 33 states, nine owner types");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(row.toward.move(row.p),row.support);}return map;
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
        var temp=Files.createTempDirectory("stock-torch ladder support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("torch ladder support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int valid=0,count=0;
                    for(var row:ROWS){
                        var p=row.p;expected(world,p,row.plant);var side=Direction.UP.move(p);var support=row.toward.move(p);
                        published.clear();pubs.drain();put(world,side,STONE);expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(side,3))),"unnotified support retained "+p);
                        if(row.valid)valid++;
                        published.clear();pubs.drain();put(world,support,AIR);expected(world,p,row.wet?WATER:AIR);
                        check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1,"native support break "+p+" "+published);
                        count++;int item=StockItemData.id("minecraft:"+row.item);
                        check(items.views().size()==count&&items.views().stream().anyMatch(v->v.stack().item()==item&&v.stack().count()==1),"native floor item "+row.item);
                    }
                    check(valid==13&&count==33,"valid/physical count "+valid+"/"+count);
                    for(var name:ROWS.stream().map(Row::item).distinct().toList()){int item=StockItemData.id("minecraft:"+name);long n=ROWS.stream().filter(r->r.item.equals(name)).count();check(items.views().stream().filter(v->v.stack().item()==item).mapToInt(v->v.stack().count()).sum()==n,"native exact item counts "+name);}
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==(row.wet?WATER:AIR),"cold lantern "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"saved native water tick "+p+" "+water);
                    else check(water.isEmpty(),"dry lantern no water tick");
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==33,"physical 33 variant drops");
            System.out.println("stock torch ladder support: 33 held rows, 33 off-side retentions, 13 valid support rows, 33 flags3 break events/drops, four water restorations/ticks5, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
