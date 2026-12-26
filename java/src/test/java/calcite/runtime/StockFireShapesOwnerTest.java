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

/** Native fire shapes shape updates in actual saved stock chunks. */
public final class StockFireShapesOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),PLANK=state("oak_planks"),SOUL_SOIL=state("soul_soil"),SOUL_SAND=state("soul_sand"),WET_FENCE=state("oak_fence","waterlogged","true"),SOUL=LiveFireShapes.soul();
    private static final BlockPos A=at(3,3),B=at(8,3),C=at(13,3),D=at(3,8),E=at(8,8),F=at(13,8),G=at(3,13),H=at(8,13),I=at(13,13);
    private static final int UP=1,NORTH=2,SOUTH=4,WEST=8,EAST=16;
    private static int fire(int age,int mask){return LiveFireShapes.state(age,mask);}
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
        var table=new StringBuilder();int[] supports={AIR,STONE,PLANK,SOUL_SOIL,SOUL_SAND,WET_FENCE};
        var states=new HashMap<Integer,Integer>();for(int age=0;age<16;age++)for(int mask=0;mask<32;mask++)states.put(fire(age,mask),100+age*32+mask);states.put(SOUL,700);
        for(int age=0;age<17;age++)for(int d=0;d<6;d++)for(int b=0;b<supports.length;b++)for(int mask=0;mask<32;mask++){
            int plant=age==16?SOUL:fire(age,31);final int soil=supports[b],faces=mask,full=b==1||b==3?1:0;
            int next=LiveFireShapes.updated(plant,dir->dir==Direction.DOWN?soil:(faces&(1<<(dir.ordinal()-1)))!=0?PLANK:AIR,()->full,s->s==PLANK?1:0);
            table.append(states.get(plant)).append('|').append(d).append('|').append(b).append('|').append(mask).append('|').append(next==0?0:states.get(next)).append('\n');
        }
        check(digest(table.toString()).equals("0da086a88ff2576dc9ef301d38918729ed966f1737deb5fa044d86208802ce2f"),"native fire shape matrix");
        check(states.size()==513&&facts.fireFuel(PLANK)&&!facts.fireFuel(WET_FENCE)&&!facts.fireFuel(STONE),"stock native fuel facts, all fire states");
        check(facts.sturdy(SOUL_SOIL,1),"actual soul soil sturdy");
        System.out.println("stock fire shapes: 19584 exact native branch rows, 513 stock states");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        map.put(A,fire(7,31));map.put(down(A),STONE);
        map.put(B,fire(5,31));map.put(north(B),PLANK);
        map.put(C,SOUL);map.put(down(C),SOUL_SOIL);
        map.put(D,fire(9,31));map.put(down(D),SOUL_SOIL);
        map.put(E,SOUL);map.put(down(E),SOUL_SAND);
        map.put(F,fire(3,31));map.put(north(F),WET_FENCE);
        map.put(G,fire(6,31));map.put(down(G),PLANK);map.put(north(G),PLANK);
        map.put(H,fire(2,31));map.put(I,SOUL);map.put(down(I),STONE);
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
        var temp=Files.createTempDirectory("stock-fire shapes-support");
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
                            if(System.nanoTime()>stop)throw new AssertionError("fire shapes chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                    published.clear();pubs.drain();put(world,east(A),STONE);expected(world,A,fire(7,0));
                    check(published.equals(List.of(new Edit(east(A),3),new Edit(A,2))),"sturdy floor resets all flags, age retained");
                    published.clear();put(world,east(B),STONE);expected(world,B,fire(5,NORTH));check(published.equals(List.of(new Edit(east(B),3),new Edit(B,2))),"one lateral fuel");
                    published.clear();put(world,west(B),PLANK);expected(world,B,fire(5,NORTH|WEST));check(published.equals(List.of(new Edit(west(B),3),new Edit(B,2))),"add lateral fuel");
                    published.clear();put(world,north(B),AIR);expected(world,B,fire(5,WEST));check(published.equals(List.of(new Edit(north(B),3),new Edit(B,2))),"remove one side fuel");
                    published.clear();pubs.drain();put(world,west(B),AIR);expected(world,B,AIR);check(published.equals(List.of(new Edit(west(B),3),new Edit(B,3)))&&events(pubs.drain(),B,fire(5,WEST))==1,"last fuel removes fire");
                    published.clear();put(world,east(C),STONE);expected(world,C,SOUL);check(published.equals(List.of(new Edit(east(C),3))),"soul soil retains soul fire");
                    published.clear();pubs.drain();put(world,down(C),STONE);expected(world,C,AIR);check(published.equals(List.of(new Edit(down(C),3),new Edit(C,3)))&&events(pubs.drain(),C,SOUL)==1,"ordinary sturdy floor cannot sustain soul fire");
                    published.clear();put(world,east(D),STONE);expected(world,D,SOUL);check(published.equals(List.of(new Edit(east(D),3),new Edit(D,2))),"normal fire above soul soil converts");
                    published.clear();put(world,east(E),STONE);expected(world,E,SOUL);check(published.equals(List.of(new Edit(east(E),3))),"soul sand retains soul fire");
                    published.clear();pubs.drain();put(world,east(F),STONE);expected(world,F,AIR);check(published.equals(List.of(new Edit(east(F),3),new Edit(F,3)))&&events(pubs.drain(),F,fire(3,31))==1,"waterlogged fuel does not burn");
                    published.clear();put(world,east(G),STONE);expected(world,G,fire(6,0));check(published.equals(List.of(new Edit(east(G),3),new Edit(G,2))),"fuel floor clears flags");
                    published.clear();pubs.drain();put(world,east(H),STONE);expected(world,H,AIR);check(published.equals(List.of(new Edit(east(H),3),new Edit(H,3)))&&events(pubs.drain(),H,fire(2,31))==1,"unsupported ordinary fire removed");
                    published.clear();pubs.drain();put(world,east(I),PLANK);expected(world,I,AIR);check(published.equals(List.of(new Edit(east(I),3),new Edit(I,3)))&&events(pubs.drain(),I,SOUL)==1,"soul fire doesn't survive on lateral fuel");
                    check(items.views().isEmpty(),"native fire loot empty");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var expected=Map.of(A,fire(7,0),B,AIR,C,AIR,D,SOUL,E,SOUL,F,AIR,G,fire(6,0),H,AIR,I,AIR);
                for(var row:expected.entrySet()){var p=row.getKey();check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.getValue(),"cold fire shape "+p);}

            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"physical no fire loot");
            System.out.println("stock fire shapes: nine held rows, six flags2 shape/age changes, five flags3 natural removal events, two soul base retentions, no loot, cold Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
