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

/** Native stair shape shape updates in actual saved stock chunks. */
public final class StockStairShapeOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone");
    private static final String[] SHAPES={"straight","outer_left","outer_right","inner_left","inner_right"};
    private static final List<String> TYPES=List.of("oak_stairs","spruce_stairs","cut_copper_stairs","waxed_oxidized_cut_copper_stairs","stone_brick_stairs","quartz_stairs","sandstone_stairs","red_sandstone_stairs","bamboo_mosaic_stairs","blackstone_stairs","white_wool_stairs","red_concrete_stairs","sulfur_brick_stairs","mossy_cobblestone_stairs","poplar_stairs","packed_ice_brick_stairs");
    private static int stair(String name,Direction face,boolean top,boolean wet,String shape){return state(name,"facing",face.name().toLowerCase(Locale.ROOT),"half",top?"top":"bottom","waterlogged",Boolean.toString(wet),"shape",shape);}
    private static Direction clockwise(Direction d){return switch(d){case NORTH->Direction.EAST;case EAST->Direction.SOUTH;case SOUTH->Direction.WEST;case WEST->Direction.NORTH;default->throw new IllegalArgumentException();};}
    private record Row(BlockPos p,String name,Direction face,boolean top,boolean wet,String expected,Direction notifyDirection,Map<Direction,Integer> neighbors){}
    private static List<Row> rows(){var out=new ArrayList<Row>();
        for(int i=0;i<16;i++){
            var face=Direction.values()[2+i%4];boolean top=i%2==1,wet=(i/2)%2==1;var right=clockwise(face);var left=right.opposite();var n=new EnumMap<Direction,Integer>(Direction.class);String expected="straight";
            switch(i%8){
                case 0->{n.put(face,stair("oak_stairs",left,top,false,"straight"));expected="outer_left";}
                case 1->{n.put(face,stair("oak_stairs",right,top,false,"straight"));expected="outer_right";}
                case 2->{n.put(face.opposite(),stair("oak_stairs",left,top,false,"straight"));expected="inner_left";}
                case 3->{n.put(face.opposite(),stair("oak_stairs",right,top,false,"straight"));expected="inner_right";}
                case 4->{n.put(face,stair("oak_stairs",right,top,false,"straight"));n.put(left,stair("oak_stairs",face,top,false,"straight"));}
                case 5->{n.put(face.opposite(),stair("oak_stairs",left,top,false,"straight"));n.put(left,stair("oak_stairs",face,top,false,"straight"));}
                case 6->{n.put(face,stair("oak_stairs",left,!top,false,"straight"));}
                case 7->{n.put(face,stair("oak_stairs",left,top,false,"straight"));n.put(face.opposite(),stair("oak_stairs",right,top,false,"straight"));expected="outer_left";}
            }
            var notify=List.of(Direction.NORTH,Direction.SOUTH,Direction.WEST,Direction.EAST).stream().filter(d->!n.containsKey(d)).findFirst().orElseThrow();
            out.add(new Row(at(i),TYPES.get(i),face,top,wet,expected,notify,Map.copyOf(n)));
        }return List.copyOf(out);
    }
    private static final List<Row> ROWS=rows();
    private static int old(Row r){return stair(r.name,r.face,r.top,r.wet,r.expected.equals("straight")?"outer_right":"straight");}
    private static int next(Row r){return stair(r.name,r.face,r.top,r.wet,r.expected);}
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
        var table=new StringBuilder();int[] neighbors=new int[9];neighbors[0]=AIR;for(int i=1;i<=8;i++)neighbors[i]=stair("oak_stairs",Direction.values()[2+(i-1)/2],i%2==0,false,"straight");
        for(int code=1;code<=16;code++){
            int c=(code-1)%8+1,plant=stair("oak_stairs",Direction.values()[2+(c-1)/2],c%2==0,code>8,"straight");
            for(int n=0;n<9;n++)for(int s=0;s<9;s++)for(int w=0;w<9;w++)for(int a=0;a<9;a++){
                int[] around={neighbors[n],neighbors[s],neighbors[w],neighbors[a]};String result=LiveStairShape.updated(plant,d->around[d.ordinal()-2]);
                int shape=Arrays.asList(SHAPES).indexOf(result);check(shape>=0,"native complete held shape");
                table.append(code).append('|').append(n).append('|').append(s).append('|').append(w).append('|').append(a).append('|').append(code+16*shape).append('|').append(code>8?1:0).append('\n');
            }
            for(int d=0;d<2;d++)table.append("V|").append(code).append('|').append(d).append('|').append(code).append('|').append(code>8?1:0).append('\n');
        }
        check(digest(table.toString()).equals("8438884c407d64c08bc9ae7a2227acae4671e2974db3132371260d8043a895e2"),"105008 exact native stair rows");
        int count=0;var types=new TreeSet<String>();for(int s=0;s<R.blockStates().size();s++)if(LiveStairShape.handles(s)){count++;types.add(R.blockName(R.blockType(s)));}
        check(count==8160&&types.size()==102&&digest(String.join("\n",types)+"\n").equals("0e63aa1ee500db637baca8645c04f6136918475795eac7e748986a37607fae43"),"actual 102 native StairBlock owners");
        check(LiveStairShape.updated(neighbors[1],d->-1)==null,"unknown behind does not assume straight");
        for(var row:ROWS)check(LiveStairShape.handles(old(row)),"sample registered stair type "+row.name);
        System.out.println("stock stair: 105008 exact native rows, 102 owners, 8160 states");
    }
    private static Map<BlockPos,Integer> initial(){var map=new HashMap<BlockPos,Integer>();for(var row:ROWS){map.put(row.p,old(row));for(var n:row.neighbors.entrySet())map.put(n.getKey().move(row.p),n.getValue());}return map;}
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
        var temp=Files.createTempDirectory("stock-stair shape-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("stair shape chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    int count=0;
                    for(var row:ROWS){var p=row.p;expected(world,p,old(row));published.clear();pubs.drain();put(world,up(p),STONE);expected(world,p,old(row));
                        check(published.stream().noneMatch(e->e.p.equals(p)),"native vertical shape unchanged");
                        published.clear();put(world,row.notifyDirection.move(p),STONE);expected(world,p,next(row));
                        check(published.stream().filter(e->e.p.equals(p)).toList().equals(List.of(new Edit(p,2))),"one native shape update "+row+" "+published);count++;
                    }
                    check(count==16&&items.views().isEmpty(),"sixteen actual shape edits, no loot");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:ROWS){var p=row.p;check(palette.get(p.x()&15,p.y()&15,p.z()&15)==next(row),"cold exact shape "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(row.wet)check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5,"saved wet shape tick "+p+" "+water);else check(water.isEmpty(),"dry stair no queue");
                }

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"physical no shape loot");
            System.out.println("stock stair shape: sixteen real held controls, sixteen vertical retentions, sixteen flags2 corner/straight changes and eight saved water queues5, no loot, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
