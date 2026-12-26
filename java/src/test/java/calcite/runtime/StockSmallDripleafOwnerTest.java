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

/** Actual stock small dripleaf pair shape, contained source water and durable cascades. */
public final class StockSmallDripleafOwnerTest {
    private static final String WORLD="minecraft:the_nether";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int AIR=state("air"),STONE=state("stone"),WATER=state("water","level","0"),
            CLAY=state("clay"),MOSS=state("moss_block"),DIRT=state("dirt"),
            DL=dripleaf(true,false,"north"),DU=dripleaf(false,false,"east"),
            WL=dripleaf(true,true,"south"),WU=dripleaf(false,true,"west");
    private record Pair(BlockPos p,int lower,int upper,int soil,boolean initiallyValid,boolean retain,boolean upperDestroyed){
        int lowerResult(){return retain?lower:lower==WL?WATER:AIR;}
        int upperResult(){return retain?upper:upperDestroyed?STONE:upper==WU?WATER:AIR;}
    }
    private static Pair pair(int i,int lower,int upper,int soil,boolean valid,boolean retain,boolean upperDestroyed){
        return new Pair(at(i),lower,upper,soil,valid,retain,upperDestroyed);
    }
    private static final List<Pair> PAIRS=List.of(
            pair(0,DL,DU,CLAY,true,false,false),pair(1,DL,DU,MOSS,true,false,false),
            pair(2,WL,WU,DIRT,true,false,false),pair(3,WL,DU,DIRT,true,false,false),
            pair(4,DL,WU,DIRT,false,false,false),pair(5,WL,WU,STONE,false,false,false),
            pair(6,WL,WU,CLAY,true,true,false),pair(7,DL,DU,MOSS,true,false,true),
            new Pair(at(10).offset(0,-5,0),WL,WU,CLAY,true,false,false));
    private static final BlockPos ORPHAN_LOWER=at(8),ORPHAN_UPPER=at(9);
    private record Edit(BlockPos p,int flags){}
    private static int state(String name,String... props){
        var p=new HashMap<String,Tag>();for(int i=0;i<props.length;i+=2)p.put(props[i],new StringTag(props[i+1]));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(p))));
    }
    private static int dripleaf(boolean lower,boolean wet,String facing){
        return state("small_dripleaf","half",lower?"lower":"upper","waterlogged",""+wet,"facing",facing);
    }
    private static BlockPos at(int i){return new BlockPos(COLUMN.x()*16+2+4*(i%4),68,COLUMN.z()*16+2+4*(i/4));}
    private static BlockPos up(BlockPos p){return p.offset(0,1,0);}
    private static BlockPos down(BlockPos p){return p.offset(0,-1,0);}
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
        int[] ids={AIR,DL,DU,WL,WU,CLAY,MOSS,DIRT,STONE,state("sunflower","half","lower")};
        var table=new StringBuilder();
        for(int s=1;s<5;s++)for(var d:Direction.values())for(int neighbor=0;neighbor<10;neighbor++)for(int b=0;b<10;b++){
            int plant=ids[s],below=ids[b];boolean wet=facts.fluid(plant)==1&&facts.source(plant);
            boolean invalid=LiveSmallDripleaf.invalid(plant,d,ids[neighbor],wet,()->below);
            table.append(s).append('|').append(d.ordinal()).append('|').append(neighbor).append('|').append(b).append('|')
                    .append(invalid?0:s).append('|').append(wet?1:0).append('\n');
        }
        check(digest(table.toString()).equals("30f936c575f3f98236e261d69ba295ac44ebceb6ecde58497767ef3841a74862"),"native small dripleaf shape matrix");
        var tags=new TreeSet<String>();
        for(int type=0;type<R.blockTypeCount();type++){
            if(LiveSmallDripleaf.supportsLower(type,false))tags.add("dry|"+R.blockName(type));
            if(LiveVegetationSupport.ordinarySupportType(type))tags.add("wet|"+R.blockName(type));
        }
        check(tags.size()==13&&digest(String.join("\n",tags)+"\n").equals("e67abedd3da0e10b831d5a198df82430661e5da69f1cdc4e9005b64e23d79314"),"native small dripleaf tags");
        check(LiveSmallDripleaf.invalid(WL,Direction.UP,AIR,true,()->{throw new AssertionError("counterpart before support read");}),"native counterpart order");
        check(!LiveSmallDripleaf.invalid(WL,Direction.UP,WU,true,()->-1),"unknown support not destructive");
        int count=0;for(int s=0;s<R.blockStates().size();s++)if(LiveSmallDripleaf.handles(s)){
            count++;check(LiveSmallDripleaf.lower(s)==R.commandText(s).contains("half=lower"),"registered half");
        }
        check(count==16,"all 16 stock states");
        System.out.println("small dripleaf native: 2400 exact shape rows, 13 exact tags, 16 registered states");
    }
    private static Map<BlockPos,Integer> initial(){
        var map=new HashMap<BlockPos,Integer>();
        for(var pair:PAIRS){map.put(pair.p,pair.lower);map.put(up(pair.p),pair.upper);map.put(down(pair.p),pair.soil);}
        map.put(ORPHAN_LOWER,WL);map.put(down(ORPHAN_LOWER),CLAY);
        map.put(ORPHAN_UPPER,WU);map.put(down(ORPHAN_UPPER),STONE);
        return map;
    }
    private static void fixture(Path region,ChunkPos c)throws Exception{
        var doc=ChunkNbtDocument.createFull(c,0);var tags=new LinkedHashMap<>(doc.tag().children());
        tags.put("isLightOn",new ByteTag((byte)1));doc=doc.withTag(new CompoundTag(tags));
        for(int y:new int[]{3,4}){
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0);
            if(c.equals(COLUMN))for(var row:initial().entrySet()){
                var p=row.getKey();if(p.y()>>4==y)palette.set(p.x()&15,p.y()&15,p.z()&15,row.getValue());
            }
            doc=doc.withSection(ChunkSectionNbt.create(y).withPalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates(),palette));
        }
        try(var f=AnvilRegionFile.open(region,c.regionX(),c.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);matrix(StockFluidFacts.open(assets.resolve("features.gz")));
        var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-small-dripleaf");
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
                            if(System.nanoTime()>stop)throw new AssertionError("stock chunk load "+p);Thread.sleep(1);}
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"actual held ticking body");
                    var world=owner.liveHooks(WORLD).orElseThrow().world();worldRef[0]=world;
                    var items=owner.liveItems(WORLD).orElseThrow();int breaks=0;
                    for(int i=0;i<PAIRS.size();i++){
                        var pair=PAIRS.get(i);var p=pair.p;var u=up(p);expected(world,p,pair.lower);expected(world,u,pair.upper);
                        owner.stockGameRules().set("block_drops",i==5?0:1);
                        pubs.drain();published.clear();var side=p.offset(1,0,0);put(world,side,STONE);
                        if(!pair.initiallyValid){
                            expected(world,p,pair.lowerResult());expected(world,u,pair.upperResult());
                            check(published.equals(List.of(new Edit(side,3),new Edit(p,3),new Edit(u,3))),"invalid lower native pair order "+published);
                            var effects=pubs.drain();check(events(effects,p,pair.lower)==1&&events(effects,u,pair.upper)==1,"invalid lower cascade events");breaks+=2;
                        }else{
                            expected(world,p,pair.lower);expected(world,u,pair.upper);
                            var upperSide=u.offset(1,0,0);put(world,upperSide,STONE);
                            expected(world,p,pair.lower);expected(world,u,pair.upper);
                            check(published.equals(List.of(new Edit(side,3),new Edit(upperSide,3))),"valid mixed-facing pair retains");
                            check(events(pubs.drain(),p,pair.lower)==0,"supported lower not broken");
                            published.clear();
                            if(pair.retain){
                                put(world,down(p),MOSS);expected(world,p,pair.lower);expected(world,u,pair.upper);
                                check(published.equals(List.of(new Edit(down(p),3))),"wet pair on alternate direct soil survives");
                            }else if(pair.upperDestroyed){
                                put(world,u,STONE);expected(world,p,AIR);
                                check(published.equals(List.of(new Edit(u,3),new Edit(p,3))),"native upper removal cascade");
                                check(events(pubs.drain(),p,pair.lower)==1,"lower natural break");breaks++;
                            }else{
                                put(world,down(p),STONE);expected(world,p,pair.lowerResult());expected(world,u,pair.upperResult());
                                check(published.equals(List.of(new Edit(down(p),3),new Edit(p,3),new Edit(u,3))),"native pair removal flags/order "+published);
                                var effects=pubs.drain();check(events(effects,p,pair.lower)==1&&events(effects,u,pair.upper)==1,"native pair events");breaks+=2;
                            }
                        }
                    }
                    owner.stockGameRules().set("block_drops",1);pubs.drain();published.clear();
                    put(world,ORPHAN_LOWER.offset(1,0,0),STONE);expected(world,ORPHAN_LOWER,WL);
                    check(events(pubs.drain(),ORPHAN_LOWER,WL)==0,"supported orphan lower retained laterally");
                    put(world,up(ORPHAN_LOWER),STONE);expected(world,ORPHAN_LOWER,WATER);
                    check(events(pubs.drain(),ORPHAN_LOWER,WL)==1,"vertical missing counterpart breaks");breaks++;
                    put(world,ORPHAN_UPPER.offset(1,0,0),STONE);expected(world,ORPHAN_UPPER,WATER);
                    check(events(pubs.drain(),ORPHAN_UPPER,WU)==1,"orphan upper support breaks");breaks++;
                    check(breaks==17&&items.views().isEmpty(),"17 native break receipts, shear-only loot empty");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var ticks=SavedChunkTicks.stockOwner().read(COLUMN,doc.tag());
                var expected=new HashMap<BlockPos,Integer>();
                for(var pair:PAIRS){expected.put(pair.p,pair.lowerResult());expected.put(up(pair.p),pair.upperResult());}
                expected.put(ORPHAN_LOWER,WATER);expected.put(ORPHAN_UPPER,WATER);
                int wet=0;
                for(var row:expected.entrySet()){
                    var p=row.getKey();var palette=doc.section(p.y()>>4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                    check(palette.get(p.x()&15,p.y()&15,p.z()&15)==row.getValue(),"cold small dripleaf "+p);
                    var water=ticks.fluids().stream().filter(t->t.position().equals(p)).toList();
                    int initial=initial().get(p);
                    if(initial==WL||initial==WU){
                        check(water.size()==1&&water.getFirst().kind()==1&&water.getFirst().delay()==5&&water.getFirst().priority()==0,"physical water tick "+p+" "+water);wet++;
                    }else check(water.isEmpty(),"dry row no water tick "+p);
                }
                check(wet==12&&expected.size()==20,"cold wet and terrain row count "+wet+"/"+expected.size());
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/the_nether/entities")).read(COLUMN);
            check(entities.entities().isEmpty(),"no-tool native small dripleaf loot none");
            System.out.println("small dripleaf: 20 saved rows, seven valid mixed-facing pairs, two invalid pairs, orphan checks and cross-section cascade, 17 events, 12 water ticks5, no-tool loot empty");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
