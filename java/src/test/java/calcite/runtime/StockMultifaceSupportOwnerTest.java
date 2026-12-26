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

/** Native multiface shape updates in actual saved stock chunks. */
public final class StockMultifaceSupportOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),
            SLAB=state("stone_slab","type","bottom"),WATER=state("water","level","0");
    private static final int DOWN=1,UP=2,NORTH=4,SOUTH=8,WEST=16,EAST=32;
    private static final BlockPos A=at(3,3),B=at(8,3),C=at(13,3),D=at(3,8),E=at(8,8),F=at(13,8),G=at(3,13),H=at(8,13),I=at(13,13);
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int vein(int kind,boolean wet,int mask){return LiveMultifaceSupport.state(kind,wet,mask);}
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
        var states=new HashSet<Integer>();var owners=new TreeSet<String>();
        int[] neighbors={AIR,STONE,LEAVES,SLAB};
        check(!facts.sturdy(LEAVES,3)&&facts.collisionFace(LEAVES,3)&&!facts.attachmentFace(SLAB,4),"native geometric support contrasts");
        for(int kind=0;kind<3;kind++){
            var table=new StringBuilder();
            for(int wet=0;wet<2;wet++)for(int mask=0;mask<64;mask++){
                int plant=vein(kind,wet!=0,mask);
                check(states.add(plant)&&LiveMultifaceSupport.mask(plant)==mask,"distinct registered multiface state");
                owners.add(R.blockName(R.blockType(plant)));
                check((facts.fluid(plant)==1)==(wet!=0),"native waterlogged state");
                for(var d:Direction.values())for(int n=0;n<neighbors.length;n++){
                    int support=neighbors[n];
                    // Mock partial slab is partial on every fixture side; actual
                    // stock horizontal geometry is probed above and below on disk.
                    int attach=n==1||n==2?1:0; int result=LiveMultifaceSupport.updated(plant,d,()->attach);
                    int encoded=result==0?0:100+wet*64+LiveMultifaceSupport.mask(result);
                    table.append(100+wet*64+mask).append('|').append(d.ordinal()).append('|').append(n).append('|')
                            .append(encoded).append('|').append(wet).append('\n');
                }
            }
            check(digest(table.toString()).equals("b87c05bfa5c02748da112810f0ff47bff6ce3cbfb82cb454628269623be953fc"),"native multiface matrix kind "+kind);
        }
        check(states.size()==384&&digest(String.join("\n",owners)+"\n").equals("846b6b213fd660a087fca3815dc116e9d4b2fefb7fef9f77d0639c463230a017"),"native exact multiface owners");
        check(LiveMultifaceSupport.updated(vein(0,false,NORTH),Direction.EAST,()->{throw new AssertionError("unnotified face queried");})
                ==vein(0,false,NORTH),"native no read on missing notified face");
        check(LiveMultifaceSupport.updated(vein(1,true,NORTH),Direction.NORTH,()->-1)==-1,"unknown support not erased");
        System.out.println("stock multiface native: 9216 exact rows across three stock owners and 384 registered states");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        map.put(A,vein(0,false,DOWN|NORTH|EAST));map.put(down(A),STONE);map.put(north(A),LEAVES);map.put(east(A),STONE);
        map.put(B,vein(0,true,WEST));map.put(west(B),STONE);
        map.put(C,vein(1,false,DOWN|NORTH|UP));map.put(down(C),STONE);map.put(north(C),STONE);map.put(up(C),STONE);
        map.put(D,vein(1,true,0));
        map.put(E,vein(1,false,NORTH|EAST));map.put(east(E),STONE);
        map.put(F,vein(2,true,DOWN|UP));map.put(down(F),STONE);map.put(up(F),STONE);
        map.put(G,vein(2,false,0));
        map.put(H,vein(0,false,EAST));map.put(east(H),LEAVES);
        map.put(I,vein(1,true,NORTH));map.put(north(I),LEAVES);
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
        var temp=Files.createTempDirectory("stock-multiface-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("multiface chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    published.clear();pubs.drain();put(world,east(A),AIR);expected(world,A,vein(0,false,DOWN|NORTH));
                    check(published.equals(List.of(new Edit(east(A),3),new Edit(A,2)))&&events(pubs.drain(),A,vein(0,false,DOWN|NORTH|EAST))==0,"clear only notified east face");
                    published.clear();put(world,north(A),STONE);expected(world,A,vein(0,false,DOWN|NORTH));
                    check(published.equals(List.of(new Edit(north(A),3))),"valid collision-only to sturdy north remains");
                    published.clear();put(world,north(A),AIR);expected(world,A,vein(0,false,DOWN));
                    check(published.equals(List.of(new Edit(north(A),3),new Edit(A,2))),"north loss only");
                    published.clear();put(world,down(A),AIR);expected(world,A,AIR);
                    check(published.equals(List.of(new Edit(down(A),3),new Edit(A,3)))&&events(pubs.drain(),A,vein(0,false,DOWN))==1,"last lichen face break");
                    published.clear();put(world,east(B),STONE);expected(world,B,vein(0,true,WEST));
                    check(published.equals(List.of(new Edit(east(B),3))),"wet unnotified face retained and scheduled");
                    published.clear();put(world,west(B),AIR);expected(world,B,WATER);
                    check(published.equals(List.of(new Edit(west(B),3),new Edit(B,3)))&&events(pubs.drain(),B,vein(0,true,WEST))==1,"last wet lichen restores water");
                    published.clear();put(world,north(C),AIR);expected(world,C,vein(1,false,DOWN|UP));
                    check(published.equals(List.of(new Edit(north(C),3),new Edit(C,2)))&&items.views().isEmpty(),"resin intermediate face no drop");
                    published.clear();put(world,up(C),AIR);expected(world,C,vein(1,false,DOWN));
                    check(published.equals(List.of(new Edit(up(C),3),new Edit(C,2)))&&items.views().isEmpty(),"second resin face loss no drop");
                    published.clear();put(world,down(C),AIR);expected(world,C,AIR);
                    check(published.equals(List.of(new Edit(down(C),3),new Edit(C,3)))&&events(pubs.drain(),C,vein(1,false,DOWN))==1&&items.views().size()==1,"final resin face one item");
                    published.clear();put(world,south(D),STONE);expected(world,D,WATER);
                    check(published.equals(List.of(new Edit(south(D),3),new Edit(D,3)))&&events(pubs.drain(),D,vein(1,true,0))==1&&items.views().size()==1,"zero-face wet resin no item and legacy water");
                    published.clear();put(world,west(E),STONE);expected(world,E,vein(1,false,NORTH|EAST));
                    check(published.equals(List.of(new Edit(west(E),3))),"unsupported unnotified north remains");
                    published.clear();put(world,east(E),AIR);expected(world,E,vein(1,false,NORTH));
                    check(published.equals(List.of(new Edit(east(E),3),new Edit(E,2)))&&items.views().size()==1,"do not proactively recheck retained north");
                    published.clear();put(world,north(E),SLAB);expected(world,E,AIR);
                    check(published.equals(List.of(new Edit(north(E),3),new Edit(E,3)))&&events(pubs.drain(),E,vein(1,false,NORTH))==1&&items.views().size()==2,"finally notified resin face breaks");
                    published.clear();put(world,up(F),AIR);expected(world,F,vein(2,true,DOWN));
                    check(published.equals(List.of(new Edit(up(F),3),new Edit(F,2))),"wet sculk vein partial loss");
                    published.clear();put(world,down(F),AIR);expected(world,F,WATER);
                    check(published.equals(List.of(new Edit(down(F),3),new Edit(F,3)))&&events(pubs.drain(),F,vein(2,true,DOWN))==1,"last wet sculk vein restores water");
                    published.clear();put(world,south(G),STONE);expected(world,G,AIR);
                    check(published.equals(List.of(new Edit(south(G),3),new Edit(G,3)))&&events(pubs.drain(),G,vein(2,false,0))==1,"zero-face dry sculk removed");
                    published.clear();put(world,east(H),SLAB);expected(world,H,AIR);
                    check(published.equals(List.of(new Edit(east(H),3),new Edit(H,3)))&&events(pubs.drain(),H,vein(0,false,EAST))==1,"collision-only face replacement with partial support removes");
                    published.clear();put(world,south(I),STONE);expected(world,I,vein(1,true,NORTH));
                    check(published.equals(List.of(new Edit(south(I),3))),"valid wet resin retains and queues");
                    int resin=StockItemData.id("minecraft:resin_clump");
                    check(items.views().size()==2&&items.views().stream().allMatch(v->v.stack().item()==resin&&v.stack().count()==1),"only native resin final-face items");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var expected=Map.of(A,AIR,B,WATER,C,AIR,D,WATER,E,AIR,F,WATER,G,AIR,H,AIR,I,vein(1,true,NORTH));
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                for(var row:expected.entrySet()){
                    var p=row.getKey();check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.getValue(),"cold multiface "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    if(List.of(B,D,F,I).contains(p))check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"cold wet multiface tick "+p+" "+water);
                    else check(water.isEmpty(),"dry multiface does not schedule water");
                }
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==2,"physical two resin drops");
            System.out.println("stock multiface: nine saved rows, six flags2 single-face changes, eight natural breaks/events, four water ticks5, two resin final-face drops, physical Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
