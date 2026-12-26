package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual held pale moss carpet shape, retained topper facts and native support removal. */
public final class StockPaleMossCarpetOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),LEAVES=state("oak_leaves","persistent","true"),
            SLAB=state("stone_slab","type","bottom"),FENCE=state("oak_fence"),WATER=state("water","level","0");
    private static final BlockPos A=at(3,3),B=at(8,3),C=at(13,3),D=at(3,8),E=at(8,8),F=at(13,8),G=at(3,13),H=at(8,13);
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int moss(int code){return LivePaleMossCarpet.state(code);}
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,68,COLUMN.z()*16+z);}
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
    private static BlockPos north(BlockPos p){return p.offset(0,0,-1);}
    private static BlockPos east(BlockPos p){return p.offset(1,0,0);}
    private static BlockPos west(BlockPos p){return p.offset(-1,0,0);}
    private static BlockPos south(BlockPos p){return p.offset(0,0,1);}
    private static int index(Direction d){return switch(d){case NORTH->0;case EAST->1;case SOUTH->2;case WEST->3;default->throw new AssertionError("not horizontal");};}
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
    private static void matrix()throws Exception{
        int[] below={AIR,STONE,moss(81),moss(121),moss(100),moss(40)};
        int[] above={AIR,moss(121),moss(40),moss(32),moss(0)};
        var table=new StringBuilder();var seen=new HashSet<Integer>();
        for(int state=0;state<162;state++){
            int plant=moss(state);check(seen.add(plant)&&LivePaleMossCarpet.code(plant)==state,"distinct registered state");
            for(int mask=0;mask<16;mask++)for(int b=0;b<below.length;b++)for(int a=0;a<above.length;a++){
                int m=mask,low=below[b],high=above[a];
                int result=LivePaleMossCarpet.updated(plant,()->low,()->high,d->(m&(1<<index(d)))!=0?1:0);
                check(result==0||LivePaleMossCarpet.handles(result),"known native result");
                table.append(100+state).append('|').append(mask).append('|').append(b).append('|').append(a).append('|')
                        .append(result==0?0:100+LivePaleMossCarpet.code(result)).append('\n');
            }
        }
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(table.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .equals("e34b781b9a552d780700dfa08e027f6fc6ff7ca4cb827e19e7f9beeac9bf3cfb"),"native moss carpet matrix");
        check(LivePaleMossCarpet.updated(moss(81),()->AIR,()->{throw new AssertionError("invalid base before above read");},
                d->{throw new AssertionError("invalid base before side read");})==0,"native survival before face updates");
        check(LivePaleMossCarpet.updated(moss(81),()->STONE,()->AIR,d->-1)==-1,"unknown attachment not erased");
        System.out.println("pale moss carpet: 162 registered states, 77760 exact native shape rows");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        for(var p:List.of(A,B,C,D,E)){map.put(down(p),STONE);map.put(p,moss(81));}
        map.put(B,moss(82));map.put(up(B),moss(1));map.put(north(B),STONE);map.put(north(up(B)),STONE);
        map.put(up(C),moss(0));map.put(east(up(C)),STONE);
        map.put(up(D),moss(1));map.put(north(up(D)),STONE);
        map.put(up(E),moss(2));map.put(north(up(E)),STONE);
        map.put(F,moss(82));map.put(north(F),STONE);
        map.put(G,moss(1));map.put(down(G),STONE);map.put(north(G),STONE);
        map.put(H,moss(81));map.put(down(H),WATER);
        return map;
    }
    private static void fixture(Path region)throws Exception{
        var doc=ChunkNbtDocument.createFull(COLUMN,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
        for(var row:initial().entrySet()){var p=row.getKey();palette.set(p.x()&15,p.y()&15,p.z()&15,row.getValue());}
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        try(var f=AnvilRegionFile.open(region,COLUMN.regionX(),COLUMN.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        matrix();
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var facts=StockFluidFacts.open(assets.resolve("features.gz"));
        check(!facts.sturdy(LEAVES,3)&&facts.collisionFace(LEAVES,3)&&!facts.attachmentFace(SLAB,5)
                &&!facts.attachmentFace(FENCE,4),"actual native side geometry contrasts");
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-pale-moss-carpet");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/the_nether/region"));fixture(region);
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
                    owner.bindEntityIds(new AtomicInteger()::incrementAndGet);var level=owner.level(WORLD);
                    try(var hold=level.holdSpawn(COLUMN)){
                        long stop=System.nanoTime()+30_000_000_000L;
                        while(!level.available(COLUMN)){
                            level.settleBetweenTicks();level.startWork(COLUMN,true);level.startWork(COLUMN,false);
                            if(System.nanoTime()>stop)throw new AssertionError("held pale moss carpet chunk not arrived");Thread.sleep(1);
                        }
                        var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                        var items=owner.liveItems(WORLD).orElseThrow();owner.stockGameRules().set("block_drops",1);
                        published.clear();put(world,east(A),STONE);expected(world,A,moss(84));
                        check(published.equals(List.of(new Edit(east(A),3),new Edit(A,2))),"base creates attached east face "+published);
                        published.clear();put(world,north(A),LEAVES);expected(world,A,moss(85));
                        check(published.equals(List.of(new Edit(north(A),3),new Edit(A,2))),"collision-only north attachment");
                        published.clear();put(world,west(A),SLAB);expected(world,A,moss(85));
                        check(published.equals(List.of(new Edit(west(A),3))),"partial collision face not a side");
                        published.clear();put(world,east(A),AIR);expected(world,A,moss(82));
                        check(published.equals(List.of(new Edit(east(A),3),new Edit(A,2))),"lost east attachment removed");
                        published.clear();put(world,east(B),STONE);expected(world,B,moss(86));expected(world,up(B),moss(1));
                        check(published.equals(List.of(new Edit(east(B),3),new Edit(B,2))),"base north low becomes tall below topper "+published);
                        pubs.drain();published.clear();put(world,north(up(B)),AIR);
                        expected(world,up(B),AIR);expected(world,B,moss(85));
                        check(published.equals(List.of(new Edit(north(up(B)),3),new Edit(up(B),3),new Edit(B,2))),"topper lost face lowers base "+published);
                        check(events(pubs.drain(),up(B),moss(1))==1&&items.views().isEmpty(),"topper no item");
                        pubs.drain();published.clear();put(world,south(up(C)),SLAB);expected(world,up(C),AIR);expected(world,C,moss(81));
                        check(published.equals(List.of(new Edit(south(up(C)),3),new Edit(up(C),3)))&&events(pubs.drain(),up(C),moss(0))==1,"nonbase cannot create new face");
                        published.clear();put(world,east(up(D)),SLAB);expected(world,up(D),AIR);expected(world,D,moss(81));
                        check(published.equals(List.of(new Edit(east(up(D)),3),new Edit(up(D),3)))&&events(pubs.drain(),up(D),moss(1))==1,"native low face pruned by missing lower face");
                        published.clear();put(world,east(up(E)),SLAB);expected(world,up(E),moss(2));expected(world,E,moss(81));
                        check(published.equals(List.of(new Edit(east(up(E)),3)))&&events(pubs.drain(),up(E),moss(2))==0,"existing tall face does not enter low pruning branch");
                        published.clear();put(world,east(F),SLAB);expected(world,F,AIR);
                        check(published.equals(List.of(new Edit(east(F),3),new Edit(F,3)))&&events(pubs.drain(),F,moss(82))==1&&items.views().size()==1,"unsupported base broken with item");
                        published.clear();put(world,east(G),SLAB);expected(world,G,AIR);
                        check(published.equals(List.of(new Edit(east(G),3),new Edit(G,3)))&&events(pubs.drain(),G,moss(1))==1&&items.views().size()==1,"nonbase requires base below");
                        published.clear();put(world,east(H),FENCE);expected(world,H,moss(81));
                        check(published.equals(List.of(new Edit(east(H),3))),"bottom survives any nonair support and partial side doesn't attach");
                        published.clear();put(world,down(H),AIR);expected(world,H,AIR);
                        check(published.equals(List.of(new Edit(down(H),3),new Edit(H,3)))&&events(pubs.drain(),H,moss(81))==1,"lost water substrate breaks bottom");
                        check(items.views().size()==2&&items.views().stream().allMatch(v->v.stack().item()==StockItemData.id("minecraft:pale_moss_carpet")&&v.stack().count()==1),"only two native base drops");
                    }
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                var expected=Map.ofEntries(Map.entry(A,moss(82)),Map.entry(B,moss(85)),Map.entry(up(B),AIR),
                        Map.entry(C,moss(81)),Map.entry(up(C),AIR),Map.entry(D,moss(81)),Map.entry(up(D),AIR),Map.entry(E,moss(81)),
                        Map.entry(up(E),moss(2)),Map.entry(F,AIR),Map.entry(G,AIR),Map.entry(H,AIR));
                for(var row:expected.entrySet()){var p=row.getKey();check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.getValue(),"cold pale moss row "+p);}
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().size()==2,"physical two native bottom drops");
            System.out.println("pale moss carpet: exact five side-state publications, six natural break events, two base-only drops, twelve cold physical rows");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
