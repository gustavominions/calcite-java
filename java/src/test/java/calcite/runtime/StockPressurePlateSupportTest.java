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

/** Native pressure plate support shape updates in actual saved stock chunks. */
public final class StockPressurePlateSupportTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence"),BOTTOM=state("stone_slab","type","bottom");
    private static final List<String> KINDS=List.of("stone","polished_blackstone","oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar","light_weighted","heavy_weighted");
    private static final BlockPos CONTROL=at(38),LAMP=CONTROL.offset(1,-1,0),CONTROL2=at(39),LAMP2=CONTROL2.offset(1,-1,0);
    private static final int ON=state("redstone_lamp","lit","true"),OFF=state("redstone_lamp","lit","false"),LAMP_KIND=state("redstone_lamp");
    private static final int LIGHT=state("light_weighted_pressure_plate","power","7"),BINARY=state("oak_pressure_plate","powered","true");
    private record Row(BlockPos p,int plant,int support,String item){}
    private static List<Row> rows(){var out=new ArrayList<Row>();int n=0;int[] soils={STONE,FENCE,LEAVES,BOTTOM};
        for(String kind:KINDS)for(int power:kind.endsWith("weighted")?List.of(0,1,7,15):List.of(0,15)){
            String name=kind+"_pressure_plate";int plant=kind.endsWith("weighted")?state(name,"power",""+power):state(name,"powered",Boolean.toString(power>0));
            out.add(new Row(at(n),plant,soils[n%4],name));n++;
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
        for(int state=20;state<82;state++)for(var d:Direction.values())for(int b=0;b<5;b++){
            final int mode=b;int support=LivePressurePlateSupport.support(b==1||b==2,()->mode==1||mode==3?1:0);
            int result=LivePressurePlateSupport.invalid(d,()->support)?0:state;
            table.append(state).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('\n');
        }
        check(digest(table.toString()).equals("940be64f86f11625708bc9eb3c79292fcd9d087c14c3e2f01f93f8b43f70c88e"),"native 1860 exact support rows");
        int count=0;var names=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LivePressurePlateSupport.handles(s)){count++;names.add(R.blockName(R.blockType(s)));}
        check(count==62&&names.size()==17&&facts.centerSupport(FENCE,1)&&!facts.sturdy(FENCE,1)&&!facts.rigidSupport(FENCE,1),"native types and actual CENTER-only fence support");
        check(LivePressurePlateSupport.support(true,()->{throw new AssertionError("native rigid short-circuits center");})==1,"native rigid precedence");
        check(LivePressurePlateSupport.poweredRemoval(LIGHT,AIR)&&LivePressurePlateSupport.poweredRemoval(BINARY,AIR)&&!LivePressurePlateSupport.poweredRemoval(LIGHT,state("light_weighted_pressure_plate","power","0"))&&
                !LivePressurePlateSupport.poweredRemoval(state("light_weighted_pressure_plate","power","0"),AIR),"native nonzero different-kind removal only");
        System.out.println("stock pressure plate support: 1860 exact native rows, 17 class owners, 62 registered states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(down(row.p),row.support);}map.put(CONTROL,LIGHT);map.put(down(CONTROL),STONE);map.put(LAMP,ON);map.put(CONTROL2,BINARY);map.put(down(CONTROL2),STONE);map.put(LAMP2,ON);return map;}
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
        var temp=Files.createTempDirectory("stock-pressure plate support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("pressure plate support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0,valid=0;var facts=StockFluidFacts.open(assets.resolve("features.gz"));
                    for(var row:ROWS){var p=row.p;expected(world,p,row.plant);var side=Direction.UP.move(p);var support=down(p);published.clear();pubs.drain();put(world,side,STONE);expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(side,3))),"offside support unchanged");
                        if(facts.rigidSupport(row.support,1)||facts.centerSupport(row.support,1))valid++;
                        published.clear();pubs.drain();put(world,support,AIR);expected(world,p,AIR);
                        check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1,"native support loss "+published);
                        count++;int item=StockItemData.id("minecraft:"+row.item);check(items.views().size()==count&&items.views().getLast().stack().item()==item,"native plate self item");
                    }
                    check(count==38&&valid>0&&valid<count,"sample all types + weighted powers "+valid);
                    expected(world,CONTROL,LIGHT);expected(world,CONTROL2,BINARY);expected(world,LAMP,ON);expected(world,LAMP2,ON);published.clear();pubs.drain();
                    put(world,CONTROL,AIR);put(world,CONTROL2,AIR);expected(world,LAMP,ON);expected(world,LAMP2,ON);
                    check(world.hasBlockTick(LAMP_KIND,LAMP)&&world.hasBlockTick(LAMP_KIND,LAMP2),"both powered removal types notify intact support neighborhood");
                    for(int i=0;i<3;i++){owner.tick();expected(world,LAMP,ON);expected(world,LAMP2,ON);}
                    owner.tick();expected(world,LAMP,OFF);expected(world,LAMP2,OFF);check(!world.hasBlockTick(LAMP_KIND,LAMP)&&!world.hasBlockTick(LAMP_KIND,LAMP2),"native delayed release");
                    System.out.println("stock plate physical valid supports: "+valid+"/38");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                for(var p:List.of(CONTROL,CONTROL2))check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold removed plate");
                for(var p:List.of(LAMP,LAMP2))check(palette.get(p.x()&15,p.y()&15,p.z()&15)==OFF,"cold released lamp");
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold plate removal "+p);}

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==38,"physical 38 plate item drops");
            System.out.println("stock pressure plate support: 38 held cases, 38 off-side retentions and flags3 break events/drops, binary and weighted powered removal informs second support neighborhood and releases two lamps after 4 ticks, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
