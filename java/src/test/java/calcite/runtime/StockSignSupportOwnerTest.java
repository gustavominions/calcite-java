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

/** Native sign support shape updates in actual saved stock chunks. */
public final class StockSignSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),FENCE=state("oak_fence"),BOTTOM=state("stone_slab","type","bottom"),WATER=state("water","level","0");
    private static final List<String> WOODS=List.of("oak","spruce","birch","jungle","acacia","dark_oak","mangrove","cherry","pale_oak","bamboo","crimson","warped","poplar");
    private record Row(BlockPos p,int plant,Direction toward,boolean wet,int support,String item,CompoundTag tag){}
    private static CompoundTag text(String message){return new CompoundTag(Map.of("messages",new ListTag(8,List.of(new StringTag(message),new StringTag(""),new StringTag(""),new StringTag(""))),"color",new StringTag("black"),"has_glowing_text",new ByteTag((byte)0)));}
    private static CompoundTag sign(BlockPos p,boolean hanging,String label){return new CompoundTag(Map.of("id",new StringTag(hanging?"minecraft:hanging_sign":"minecraft:sign"),"x",new IntTag(p.x()),"y",new IntTag(p.y()),"z",new IntTag(p.z()),"front_text",text(label),"back_text",text("back "+label),"is_waxed",new ByteTag((byte)1)));}
    private static List<Row> rows(){
        var out=new ArrayList<Row>();int n=0;
        for(String wood:WOODS)for(int kind=0;kind<3;kind++){
            var face=Direction.values()[2+n%4];var toward=kind==0?Direction.DOWN:kind==1?face.opposite():Direction.UP;
            boolean wet=n%2==1;var p=at(n);String name=wood+(kind==0?"_sign":kind==1?"_wall_sign":"_hanging_sign");
            int plant=kind==0?state(name,"rotation",""+(n%16),"waterlogged",Boolean.toString(wet)):kind==1?state(name,"facing",face.name().toLowerCase(Locale.ROOT),"waterlogged",Boolean.toString(wet)):
                    state(name,"rotation",""+(n%16),"attached",Boolean.toString(n%3==0),"waterlogged",Boolean.toString(wet));
            int support=switch(n%5){case 0->STONE;case 1->LEAVES;case 2->FENCE;case 3->BOTTOM;default->AIR;};
            out.add(new Row(p,plant,toward,wet,support,wood+(kind==2?"_hanging_sign":"_sign"),sign(p,kind==2,name+" "+n)));n++;
        }
        return List.copyOf(out);
    }
    private static final BlockPos EXTRA=at(39),MISSING=at(40);
    private static final int CONTROL=state("oak_sign","rotation","0","waterlogged","false");
    private static CompoundTag extra(){var map=new HashMap<>(sign(EXTRA,false,"preserve unsupported row").children());map.put("unrecognized_test",new StringTag("preserve"));return new CompoundTag(map);}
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
        for(int state=20;state<32;state++)for(var d:Direction.values())for(int b=0;b<7;b++){
            boolean hanging=state>=22&&state<24,wet=state%2==1;var toward=state<22?Direction.DOWN:hanging?Direction.UP:Direction.values()[2+(state-24)/2].opposite();
            int support=hanging?(b==1||b==3||b==5?1:0):(b==1||b==2||b==5?1:0);
            int result=LiveSignSupport.invalid(toward,d,()->support)?0:state;
            table.append(state).append('|').append(d.ordinal()).append('|').append(b).append('|').append(result).append('|').append(wet&&result!=0?1:0).append('\n');
        }
        check(digest(table.toString()).equals("1788f30e0276940de8b19ce70b8733503803106f51a96b7a48cf59b8f914af67"),"native 504 exact sign shapes");
        int count=0;var names=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LiveSignSupport.handles(s)){count++;names.add(R.blockName(R.blockType(s)));}
        check(count==1352&&names.size()==39,"actual native three sign families, 1352 states");
        check(facts.solid(STONE)&&facts.centerSupport(BOTTOM,0),"physical stock static geometry");
        System.out.println("stock sign support: 504 exact native rows, 39 class owners, 1352 registered states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,row.plant);map.put(row.toward.move(row.p),row.support);}map.put(EXTRA,CONTROL);map.put(MISSING,CONTROL);map.put(down(EXTRA),STONE);map.put(down(MISSING),STONE);return map;}
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        if(c.equals(COLUMN)){var rows=new ArrayList<Tag>(ROWS.stream().map(r->(Tag)r.tag).toList());rows.add(extra());tags.put("block_entities",new ListTag(10,rows));}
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
        var temp=Files.createTempDirectory("stock-sign support-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("sign support chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0,wet=0;
                    for(var row:ROWS){
                        var p=row.p;expected(world,p,row.plant);check(world.blockEntity(p).orElseThrow().equals(row.tag),"ordinary saved sign text owner "+p);
                        var side=row.toward.opposite().move(p);var support=row.toward.move(p);published.clear();pubs.drain();put(world,side,STONE);expected(world,p,row.plant);
                        check(published.equals(List.of(new Edit(side,3)))&&world.blockEntity(p).orElseThrow().equals(row.tag),"offside preserves sign text and state");
                        published.clear();pubs.drain();put(world,support,row.support==AIR?WATER:AIR);expected(world,p,row.wet?WATER:AIR);
                        check(published.equals(List.of(new Edit(support,3),new Edit(p,3)))&&events(pubs.drain(),p,row.plant)==1&&world.blockEntity(p).isEmpty(),"native sign destruction and passive row retirement "+p+" "+published);
                        count++;if(row.wet)wet++;
                        int item=StockItemData.id("minecraft:"+row.item);check(items.views().size()==count&&items.views().stream().anyMatch(v->v.stack().item()==item&&v.stack().count()==1),"plain native sign item");
                    }
                    check(count==39&&wet==19,"all type witness counts");
                    published.clear();pubs.drain();put(world,down(EXTRA),AIR);put(world,down(MISSING),AIR);
                    expected(world,EXTRA,CONTROL);expected(world,MISSING,CONTROL);
                    check(world.blockEntity(EXTRA).orElseThrow().equals(extra())&&world.blockEntity(MISSING).isEmpty()&&items.views().size()==39,"unrecognized and missing sign rows fail closed");
                    check(published.equals(List.of(new Edit(down(EXTRA),3),new Edit(down(MISSING),3)))&&events(pubs.drain(),EXTRA,CONTROL)==0,"no unsupported removal publication");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                check(((ListTag)doc.tag().children().get("block_entities")).elements().equals(List.of(extra())),"cold all admitted passive rows retired, unsupported row preserved");
                for(var p:List.of(EXTRA,MISSING))check(palette.get(p.x()&15,p.y()&15,p.z()&15)==CONTROL,"cold unsupported sign retained");
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==(row.wet?WATER:AIR),"cold sign support "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5,"saved water restoration "+p+" "+water);
                    else check(water.isEmpty(),"dry sign no water tick");
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==39,"physical 39 mapped sign drops");
            System.out.println("stock sign support: 39 held canonical sign rows, 39 off-side retentions with text, 39 flags3 break events/drops, 19 water restorations/ticks5, passive saved rows retired, two unsupported controls preserved, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
