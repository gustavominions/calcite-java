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

/** Native diode support shape updates in actual saved stock chunks. */
public final class StockDiodeSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),FENCE=state("oak_fence"),LEAVES=state("oak_leaves","persistent","true");
    private static final BlockPos LOCK=at(16),SIDE=LOCK.offset(1,0,0),CONTROL=at(18),FRONT=CONTROL.offset(-1,0,0),LAMP=FRONT.offset(0,0,1);
    private static final int ON=state("redstone_lamp","lit","true"),OFF=state("redstone_lamp","lit","false"),LAMP_KIND=state("redstone_lamp");
    private record Row(BlockPos p,int plant,int support,boolean comparator,boolean shapeOnly,boolean powered){}
    private static int repeater(Direction face,int delay,boolean locked,boolean powered){return state("repeater","facing",face.name().toLowerCase(Locale.ROOT),"delay",""+delay,"locked",Boolean.toString(locked),"powered",Boolean.toString(powered));}
    private static int comparator(Direction face,boolean subtract,boolean powered){return state("comparator","facing",face.name().toLowerCase(Locale.ROOT),"mode",subtract?"subtract":"compare","powered",Boolean.toString(powered));}
    private static CompoundTag comp(BlockPos p,boolean powered){return new CompoundTag(Map.of("id",new StringTag("minecraft:comparator"),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"OutputSignal",new IntTag(powered?15:0)));}
    private static List<Row> rows(){var out=new ArrayList<Row>();int n=0;for(boolean comparator:List.of(false,true))for(var face:List.of(Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST))for(boolean powered:List.of(false,true)){
        int plant=comparator?comparator(face,n%4<2,powered):repeater(face,n/2+1,false,powered);out.add(new Row(at(n),plant,n%4<2?STONE:FENCE,comparator,n%2==1,powered));n++;
    }return List.copyOf(out);}
    private static final List<Row> ROWS=rows();
    private static final int LOCKED=repeater(Direction.NORTH,1,true,false),UNLOCKED=repeater(Direction.NORTH,1,false,false),SIDE_POWERED=repeater(Direction.EAST,1,false,true),COMP=comparator(Direction.EAST,false,true);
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
        var table=new StringBuilder();for(int state=20;state<36;state++)for(var d:Direction.values())for(int rigid=0;rigid<2;rigid++)for(int lock=0;lock<2;lock++){
            var face=Direction.values()[2+((state-20)%8)/2];int next=state;
            if(d==Direction.DOWN&&rigid==0)next=0;
            else if(state<28&&LiveDiodeSupport.refreshLock(face,d))next=(state&~1)+lock;
            table.append(state).append('|').append(d.ordinal()).append('|').append(rigid).append('|').append(lock).append('|').append(next).append('\n');
        }
        check(digest(table.toString()).equals("a951da27ddf4f206133df512b2e11a5aaea00b82c6d671ce05eab65185409d66"),"native 384 exact support/lock rows");
        int count=0;for(int s=0;s<R.blockStates().size();s++)if(LiveDiodeSupport.handles(s))count++;
        check(count==80&&facts.rigidSupport(STONE,1)&&!facts.rigidSupport(FENCE,1)&&facts.centerSupport(FENCE,1),"native 80 states, rigid vs center");
        check(LiveDiodeSupport.removed(COMP,AIR)&&!LiveDiodeSupport.removed(COMP,comparator(Direction.EAST,false,false)),"native different-kind removal");
        System.out.println("stock diode support: 384 exact native rows, two owners, 80 registered states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(down(row.p),row.support);}map.put(LOCK,UNLOCKED);map.put(down(LOCK),STONE);map.put(SIDE,SIDE_POWERED);map.put(down(SIDE),STONE);map.put(CONTROL,COMP);map.put(down(CONTROL),STONE);map.put(FRONT,STONE);map.put(LAMP,ON);return map;}
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);

        if(c.equals(COLUMN)){var tagsRows=new ArrayList<Tag>();for(var row:ROWS)if(row.comparator)tagsRows.add(comp(row.p,row.powered));tagsRows.add(comp(CONTROL,true));tags.put("block_entities",new ListTag(10,tagsRows));}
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
        var temp=Files.createTempDirectory("stock-diode support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("diode support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0;
                    for(var row:ROWS){var p=row.p;expected(world,p,row.plant);var side=Direction.UP.move(p);var support=down(p);published.clear();pubs.drain();
                        check(world.replace(side,STONE,2).isPresent(),"offside shape notification");expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(side,2))),"offside lock/survival remains");
                        published.clear();pubs.drain();int flags=row.shapeOnly?2:3;check(world.replace(support,AIR,flags).isPresent(),"real support edit");expected(world,p,AIR);
                        check(published.equals(List.of(new Edit(support,flags),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==(row.shapeOnly?1:0),"native separate neighbor/no-particle versus shape/destroy "+row+" "+published);
                        count++;int item=StockItemData.id(row.comparator?"minecraft:comparator":"minecraft:repeater");check(items.views().size()==count&&items.views().getLast().stack().item()==item,"native diode item");
                        if(row.comparator)check(world.blockEntity(p).isEmpty(),"native comparator row retired");
                    }
                    expected(world,LOCK,UNLOCKED);published.clear();pubs.drain();check(world.replace(up(LOCK),STONE,2).isPresent(),"vertical shape trigger");expected(world,LOCK,LOCKED);
                    check(published.equals(List.of(new Edit(up(LOCK),2),new Edit(LOCK,2))),"native perpendicular vertical lock refresh");
                    published.clear();check(world.replace(SIDE,AIR,2).isPresent(),"side power withdrawn");expected(world,LOCK,UNLOCKED);
                    check(published.equals(List.of(new Edit(SIDE,2),new Edit(LOCK,2))),"native side lock clears");
                    expected(world,CONTROL,COMP);expected(world,LAMP,ON);published.clear();pubs.drain();put(world,CONTROL,AIR);expected(world,LAMP,ON);
                    check(world.hasBlockTick(LAMP_KIND,LAMP)&&world.blockEntity(CONTROL).isEmpty(),"ordinary diode removal front neighborhood and comparator row retired");
                    for(int i=0;i<3;i++){owner.tick();expected(world,LAMP,ON);}owner.tick();expected(world,LAMP,OFF);
                    check(count==16&&!world.hasBlockTick(LAMP_KIND,LAMP),"native four tick lamp release");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(CONTROL.x()&15,CONTROL.y()&15,CONTROL.z()&15)==AIR&&palette.get(LAMP.x()&15,LAMP.y()&15,LAMP.z()&15)==OFF,"cold comparator removed/lamp off");
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold diode removal "+p);}
                check(((ListTag)doc.tag().children().get("block_entities")).elements().isEmpty(),"all comparator rows retired physically");

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==16,"physical 16 diode drops");
            System.out.println("stock diode support: 16 held support cases, eight native neighbor no-particle removals + eight shape break events, two lock updates, comparator row retirement and front removal lamp release after 4 ticks, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
