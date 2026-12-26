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

/** Native face switch support shape updates in actual saved stock chunks. */
public final class StockFaceSwitchSupportTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence");
    private static final List<String> KINDS=List.of("lever","stone_button","polished_blackstone_button","oak_button","spruce_button","birch_button","jungle_button","acacia_button","dark_oak_button","mangrove_button","cherry_button","pale_oak_button","bamboo_button","crimson_button","warped_button","poplar_button");
    private static final BlockPos CONTROL=at(32),LAMP=CONTROL.offset(1,-1,0);
    private static final int ON=state("redstone_lamp","lit","true"),OFF=state("redstone_lamp","lit","false"),LAMP_KIND=state("redstone_lamp");
    private static final int LEVER=state("lever","face","floor","facing","north","powered","true");
    private record Row(BlockPos p,int plant,Direction toward,int support,String item){}
    private static List<Row> rows(){var out=new ArrayList<Row>();int n=0;
        for(String kind:KINDS)for(boolean powered:List.of(false,true)){
            int mode=n%3;var face=Direction.values()[2+(n/3)%4];var toward=mode==0?Direction.DOWN:mode==1?Direction.UP:face.opposite();
            int plant=state(kind,"face",mode==0?"floor":mode==1?"ceiling":"wall","facing",face.name().toLowerCase(Locale.ROOT),"powered",Boolean.toString(powered));
            int support=n%4<2?STONE:n%4==2?FENCE:LEAVES;out.add(new Row(at(n),plant,toward,support,kind));n++;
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
        for(int state=20;state<32;state++)for(var d:Direction.values())for(int b=0;b<5;b++){
            var toward=state<24?Direction.DOWN:state<28?Direction.UP:Direction.values()[2+(state-20)%4].opposite();int solid=b==1||b==3?1:0;
            int result=LiveFaceSwitchSupport.invalid(toward,d,()->solid)?0:state;
            table.append(state).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('\n');
        }
        check(digest(table.toString()).equals("4f5732753ade3f23ab42c7c5a9daba21a236b5d98a3363ac74743b3ca2a48029"),"native 360 exact shape rows");
        int count=0;var names=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LiveFaceSwitchSupport.handles(s)){count++;names.add(R.blockName(R.blockType(s)));}
        check(count==384&&names.size()==16&&facts.sturdy(STONE,1)&&!facts.sturdy(FENCE,1),"native switch types and actual FULL-v-center contrast");
        check(LiveFaceSwitchSupport.poweredRemoval(LEVER,AIR)&&!LiveFaceSwitchSupport.poweredRemoval(LEVER,state("lever","powered","false"))&&!LiveFaceSwitchSupport.poweredRemoval(state("lever","powered","false"),AIR),"native powered different-kind removal only");
        System.out.println("stock face switch support: 360 exact native rows, 16 class owners, 384 registered states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(row.toward.move(row.p),row.support);}map.put(CONTROL,LEVER);map.put(down(CONTROL),STONE);map.put(LAMP,ON);return map;}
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
        var temp=Files.createTempDirectory("stock-face switch support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("face switch support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0,valid=0;
                    for(var row:ROWS){var p=row.p;expected(world,p,row.plant);var side=row.toward.opposite().move(p);var support=row.toward.move(p);published.clear();pubs.drain();put(world,side,STONE);expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(side,3))),"off-side support unchanged");
                        if(row.support==STONE)valid++;
                        published.clear();pubs.drain();put(world,support,AIR);expected(world,p,AIR);
                        check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1,"native support loss "+published);
                        count++;int item=StockItemData.id("minecraft:"+row.item);check(items.views().size()==count&&items.views().getLast().stack().item()==item,"native switch self item");
                    }
                    check(valid==16&&count==32,"sample every switch type & powered value");
                    expected(world,CONTROL,LEVER);expected(world,LAMP,ON);published.clear();pubs.drain();
                    // The lever is not adjacent to this lamp: the lamp is beside the supporting stone.
                    put(world,CONTROL,AIR);expected(world,LAMP,ON);check(world.hasBlockTick(LAMP_KIND,LAMP),"powered removal explicitly notifies second support neighborhood");
                    for(int i=0;i<3;i++){owner.tick();expected(world,LAMP,ON);}
                    owner.tick();expected(world,LAMP,OFF);check(!world.hasBlockTick(LAMP_KIND,LAMP),"native delayed release");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(palette.get(CONTROL.x()&15,CONTROL.y()&15,CONTROL.z()&15)==AIR&&palette.get(LAMP.x()&15,LAMP.y()&15,LAMP.z()&15)==OFF,"cold lever removed/lamp off");
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold switch removal "+p);}

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==32,"physical 32 switch item drops");
            System.out.println("stock face switch support: 32 held cases, 32 off-side retentions and flags3 break events/drops, real powered removal informs second support neighborhood and releases lamp after 4 ticks, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
