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

/** Native banner support shape updates in actual saved stock chunks. */
public final class StockBannerSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence"),BOTTOM=state("stone_slab","type","bottom"),WATER=state("water","level","0");
    private static final List<String> COLORS=List.of("white","orange","magenta","light_blue","yellow","lime","pink","gray","light_gray","cyan","purple","blue","brown","green","red","black");
    private static final BlockPos BAD=at(32);
    private static final int CONTROL=state("red_banner","rotation","0");
    private static final ListTag PATTERN=new ListTag(10,List.of(new CompoundTag(Map.of("color",new StringTag("red"),"pattern",new StringTag("minecraft:creeper")))));
    private record Row(BlockPos p,int plant,Direction toward,int support,String item,CompoundTag tag){}
    private static CompoundTag banner(BlockPos p,String label){return new CompoundTag(Map.of("id",new StringTag("minecraft:banner"),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"patterns",PATTERN,"CustomName",new StringTag(label)));}
    private static CompoundTag bad(){var map=new HashMap<>(banner(BAD,"invalid owner").children());map.put("id",new StringTag("minecraft:chest"));return new CompoundTag(map);}
    private static List<Row> rows(){var out=new ArrayList<Row>();int n=0;
        for(String color:COLORS)for(boolean wall:List.of(false,true)){
            var face=Direction.values()[2+(n/2)%4];var toward=wall?face.opposite():Direction.DOWN;var p=at(n);
            int plant=wall?state(color+"_wall_banner","facing",face.name().toLowerCase(Locale.ROOT)):state(color+"_banner","rotation",""+(n/2));
            int support=switch(n%5){case 0->STONE;case 1->LEAVES;case 2->FENCE;case 3->BOTTOM;default->AIR;};
            out.add(new Row(p,plant,toward,support,color+"_banner",banner(p,color+" "+n)));n++;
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
        for(int state=20;state<25;state++)for(var d:Direction.values())for(int b=0;b<7;b++){
            var toward=state==20?Direction.DOWN:Direction.values()[2+state-21].opposite();int solid=b==1||b==2||b==5?1:0;
            int result=LiveBannerSupport.invalid(toward,d,()->solid)?0:state;
            table.append(state).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('\n');
        }
        check(digest(table.toString()).equals("71908e7762f1d110f63e5d1430b35872cbe61f72c2c938feb7daabe9913268ae"),"native 210 exact banner shapes");
        int count=0;var names=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LiveBannerSupport.handles(s)){count++;names.add(R.blockName(R.blockType(s)));}
        check(count==320&&names.size()==32&&facts.solid(STONE)&&!facts.solid(AIR),"native 320 banner states and actual solid fact");
        System.out.println("stock banner support: 210 exact native rows, 32 class owners, 320 registered states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(row.toward.move(row.p),row.support);}map.put(BAD,CONTROL);map.put(down(BAD),STONE);return map;}
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        if(c.equals(COLUMN)){var rows=new ArrayList<Tag>(ROWS.stream().map(r->(Tag)r.tag).toList());rows.add(bad());tags.put("block_entities",new ListTag(10,rows));}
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
        var temp=Files.createTempDirectory("stock-banner support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("banner support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0;
                    for(var row:ROWS){var p=row.p;expected(world,p,row.plant);check(world.blockEntity(p).orElseThrow().equals(row.tag),"actual full banner row");
                        var side=row.toward.opposite().move(p);var support=row.toward.move(p);published.clear();pubs.drain();put(world,side,STONE);expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(side,3)))&&world.blockEntity(p).orElseThrow().equals(row.tag),"offside preserves banner row");
                        published.clear();pubs.drain();put(world,support,row.support==AIR?WATER:AIR);expected(world,p,AIR);
                        check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1&&world.blockEntity(p).isEmpty(),"banner break and retirement "+p+" "+published);
                        count++;int item=StockItemData.id("minecraft:"+row.item);
                        var expected=new CompoundTag(Map.of("id",new StringTag("minecraft:"+row.item),"count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:banner_patterns",PATTERN,"minecraft:custom_name",row.tag.children().get("CustomName")))));
                        check(items.views().size()==count&&items.views().getLast().stack().item()==item&&StockItemData.toSavedPlay(items.views().getLast().stack()).equals(expected),"exact native mapped pattern/name drop "+expected+" "+items.views().getLast().stack());
                    }
                    published.clear();pubs.drain();put(world,down(BAD),AIR);expected(world,BAD,CONTROL);
                    check(world.blockEntity(BAD).orElseThrow().equals(bad())&&items.views().size()==32&&published.equals(List.of(new Edit(down(BAD),3))),"bad banner saved identity fails closed");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(((ListTag)doc.tag().children().get("block_entities")).elements().equals(List.of(bad())),"cold all admitted banner rows retired and invalid preserved");
                check(palette.get(BAD.x()&15,BAD.y()&15,BAD.z()&15)==CONTROL,"cold invalid banner retained");
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==AIR,"cold banner removal "+p);}

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==32,"physical 32 mapped decorated banner drops");
            for(var row:ROWS){var wanted=new CompoundTag(Map.of("id",new StringTag("minecraft:"+row.item),"count",new IntTag(1),"components",new CompoundTag(Map.of("minecraft:banner_patterns",PATTERN,"minecraft:custom_name",row.tag.children().get("CustomName")))));
                check(entities.entities().stream().anyMatch(e->wanted.equals(e.children().get("Item"))),"cold exact decorated item "+wanted);}

            System.out.println("stock banner support: 32 held decorated rows, 32 off-side retentions, 32 flags3 breaks/events and exact named patterned drops, one wrong-id control retained, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
