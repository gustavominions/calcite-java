package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.ChunkTickets.Ticket;
import calcite.game.ChunkTickets.Type;
import calcite.game.PlayDiggingBinding;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class LiveGrowingPlantsTest {
    private static final String WORLD="minecraft:overworld";
    private static final ChunkPos COLUMN=new ChunkPos(80,90);
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int KELP=state("kelp"),KELP_BODY=state("kelp_plant"),WATER=state("water"),
            AIR=state("air"),STONE=state("stone"),MAGMA=state("magma_block");
    private static final BlockPos KELP_AT=at(2,2),TWIST=at(6,2),WEEP=at(10,2),CAVE=at(13,5),
            BERRIES=at(8,6),LOST_KELP=at(2,10),LOST_CAVE=at(6,10),SUPPRESSED=at(12,10),OLD=at(12,13);
    private static final class Draw extends Random{
        final ArrayDeque<Double> doubles;
        final ArrayDeque<Float> floats;
        Draw(List<Double> doubles,List<Float> floats){this.doubles=new ArrayDeque<>(doubles);this.floats=new ArrayDeque<>(floats);}
        @Override protected int next(int bits){throw new AssertionError("unexpected random bits");}
        @Override public double nextDouble(){return doubles.removeFirst();}
        @Override public float nextFloat(){return floats.removeFirst();}
        void done(){check(doubles.isEmpty()&&floats.isEmpty(),"unconsumed growth draw");}
    }
    private static int state(String name){return R.blockStates().decode(new StringTag("minecraft:"+name));}
    private static int head(String name,int age,boolean berries){
        var props=new HashMap<String,Tag>();props.put("age",new StringTag(""+age));
        if(name.equals("cave_vines"))props.put("berries",new StringTag(""+berries));
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"properties",new CompoundTag(props))));
    }
    private static int caveBody(boolean berries){
        return R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:cave_vines_plant"),
                "properties",new CompoundTag(Map.of("berries",new StringTag(""+berries))))));
    }
    private static BlockPos at(int x,int z){return new BlockPos(COLUMN.x()*16+x,64,COLUMN.z()*16+z);}
    private static void check(boolean ok,String s){if(!ok)throw new AssertionError(s);}
    private static void put(LivePlayWorld world,BlockPos p,int s)throws Exception{
        if(world.state(p).orElseThrow()!=s)check(world.replace(p,s,3).isPresent(),"place "+p);
    }
    private static void expected(LivePlayWorld w,BlockPos p,int s){
        check(w.state(p).orElseThrow()==s,"state "+p+" "+R.commandText(w.state(p).orElseThrow()));
    }
    private static void plant(LivePlayWorld w,BlockPos p,int s,boolean up)throws Exception{
        put(w,p.offset(0,up?-1:1,0),STONE);put(w,p,s);
    }
    private static void random(LiveSimulationHooks live,BlockPos p,List<Double> ds,Float... fs){
        var random=new Draw(ds,List.of(fs));live.randomTick(p,random);random.done();
    }
    private static boolean event(List<LiveBlockPublications.Packet> packets,BlockPos pos,int state){
        byte[] wanted=PlayDiggingBinding.levelEvent(2001,pos,state,false);
        return packets.stream().anyMatch(p->Arrays.equals(p.body(),wanted));
    }
    private static int count(LiveItemEntities items,String item){
        int id=StockItemData.id("minecraft:"+item);
        return items.views().stream().filter(v->v.stack().item()==id).mapToInt(v->v.stack().count()).sum();
    }
    private record Edit(BlockPos pos,int flags){}
    private static int regrow(LivePlayWorld world,BlockPos oldTip,int replacement,Random shapeRng,long seed)throws Exception{
        var expected=new Random(seed);int age=expected.nextInt(25);shapeRng.setSeed(seed);
        put(world,oldTip,replacement);
        check(shapeRng.nextInt()==expected.nextInt(),"exact one native body→head age draw");
        return age;
    }
    private static void fixture(Path region,ChunkPos pos)throws Exception{
        var doc=ChunkNbtDocument.createFull(pos,-4);
        var tags=new LinkedHashMap<>(doc.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
        doc=doc.withTag(new CompoundTag(tags)).withSection(ChunkSectionNbt.create(4).withPalette(RuntimePalette.Kind.BLOCK_STATES,
                R.blockStates(),new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates().size(),0)));
        try(var f=AnvilRegionFile.open(region,pos.regionX(),pos.regionZ(),true)){doc.writeTo(f,AnvilCompression.DEFLATE,1);}
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-growing-plants");
        try{
            var root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var region=Files.createDirectories(root.resolve("dimensions/minecraft/overworld/region"));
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
                    owner.stockGameRules().set("random_tick_speed",0);owner.stockGameRules().set("spawn_mobs",0);
                    var level=owner.level(WORLD);
                    level.restoreTickets(List.of(new TicketSavedData.Restored(COLUMN,new Ticket(Type.FORCED,31))));
                    level.settleBetweenTicks();
                    for(var p:level.fullDemand().stream().filter(p->Math.abs(p.x()-COLUMN.x())<=2&&Math.abs(p.z()-COLUMN.z())<=2).toList()){
                        long stop=System.nanoTime()+10_000_000_000L;
                        while(!level.available(p)){
                            level.startWork(p,true);level.startWork(p,false);
                            if(System.nanoTime()>stop)throw new AssertionError("saved column load "+p);
                            Thread.sleep(1);
                        }
                    }
                    level.promoteWaitingBodies();level.settleBetweenTicks();owner.tick();
                    check(level.blocksTicking(COLUMN),"real ticking body");
                    var live=owner.liveHooks(WORLD).orElseThrow();var world=live.world();var items=owner.liveItems(WORLD).orElseThrow();
                    worldRef[0]=world;
                    var shapeRng=(Random)owner.commandLootRandom(WORLD).orElseThrow();
                    plant(world,KELP_AT,head("kelp",4,false),true);
                    var flowing=R.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:water"),
                            "properties",new CompoundTag(Map.of("level",new StringTag("4"))))));
                    var kelpTip=KELP_AT.offset(0,1,0);
                    put(world,kelpTip,flowing);published.clear();
                    random(live,KELP_AT,List.of(.1));
                    expected(world,KELP_AT,KELP_BODY);expected(world,kelpTip,head("kelp",5,false));
                    check(published.equals(List.of(new Edit(kelpTip,3),new Edit(KELP_AT,2))),"native nested kelp conversion flags "+published);
                    published.clear();int ka=regrow(world,kelpTip,WATER,shapeRng,1234);
                    expected(world,KELP_AT,head("kelp",ka,false));expected(world,kelpTip,WATER);
                    check(published.equals(List.of(new Edit(kelpTip,3),new Edit(KELP_AT,2))),"native kelp body to head");
                    plant(world,TWIST,head("twisting_vines",3,false),true);var twistingTip=TWIST.offset(0,1,0);published.clear();
                    random(live,TWIST,List.of(.05));expected(world,TWIST,state("twisting_vines_plant"));
                    expected(world,twistingTip,head("twisting_vines",4,false));
                    check(published.equals(List.of(new Edit(twistingTip,3),new Edit(TWIST,2))),"twisting nested conversion");
                    int ta=regrow(world,twistingTip,AIR,shapeRng,2234);expected(world,TWIST,head("twisting_vines",ta,false));
                    plant(world,WEEP,head("weeping_vines",20,false),false);var weepingTip=WEEP.offset(0,-1,0);published.clear();
                    random(live,WEEP,List.of(.05));expected(world,WEEP,state("weeping_vines_plant"));
                    expected(world,weepingTip,head("weeping_vines",21,false));
                    check(published.equals(List.of(new Edit(weepingTip,3),new Edit(WEEP,2))),"weeping nested across section");
                    int wa=regrow(world,weepingTip,AIR,shapeRng,3234);expected(world,WEEP,head("weeping_vines",wa,false));
                    plant(world,CAVE,head("cave_vines",4,true),false);var caveTip=CAVE.offset(0,-1,0);published.clear();
                    random(live,CAVE,List.of(.05),.12F);expected(world,CAVE,caveBody(true));
                    expected(world,caveTip,head("cave_vines",5,false));
                    check(published.equals(List.of(new Edit(caveTip,3),new Edit(CAVE,2))),"cave vine berry-preserving body");
                    int ca=regrow(world,caveTip,AIR,shapeRng,4234);expected(world,CAVE,head("cave_vines",ca,true));
                    plant(world,BERRIES,head("cave_vines",0,false),false);var newBerry=BERRIES.offset(0,-1,0);published.clear();
                    random(live,BERRIES,List.of(.05),.1F);expected(world,BERRIES,caveBody(false));
                    expected(world,newBerry,head("cave_vines",1,true));
                    check(published.equals(List.of(new Edit(newBerry,3),new Edit(BERRIES,2))),"new tip berries independent of old body");
                    plant(world,OLD,head("twisting_vines",25,false),true);published.clear();
                    random(live,OLD,List.of());expected(world,OLD,head("twisting_vines",25,false));
                    check(published.isEmpty(),"max age no draw");
                    plant(world,LOST_KELP,KELP,true);
                    put(world,LOST_KELP.offset(0,-1,0),MAGMA);
                    check(world.hasBlockTick(KELP,LOST_KELP),"magma excluded from kelp support");
                    plant(world,LOST_CAVE,head("cave_vines",2,true),false);
                    put(world,LOST_CAVE.offset(0,1,0),AIR);
                    check(world.hasBlockTick(state("cave_vines"),LOST_CAVE),"unsupported cave head scheduled");
                    pubs.drain();owner.tick();
                    expected(world,LOST_KELP,WATER);expected(world,LOST_CAVE,AIR);
                    var effects=pubs.drain();
                    check(event(effects,LOST_KELP,KELP)&&event(effects,LOST_CAVE,head("cave_vines",2,true)),"real break receipts");
                    check(count(items,"kelp")==1&&count(items,"glow_berries")==1,"ordinary kelp and berry loot");
                    plant(world,SUPPRESSED,KELP,true);owner.stockGameRules().set("block_drops",0);
                    put(world,SUPPRESSED.offset(0,-1,0),AIR);check(world.hasBlockTick(KELP,SUPPRESSED),"unsupported kelp scheduled");
                    owner.tick();expected(world,SUPPRESSED,WATER);
                    check(count(items,"kelp")==1&&event(pubs.drain(),SUPPRESSED,KELP),"suppressed kelp restores real water");
                }
            }
            try(var f=AnvilRegionFile.openReadOnly(region,COLUMN.regionX(),COLUMN.regionZ())){
                var doc=ChunkNbtDocument.readFrom(f,COLUMN).orElseThrow();
                var palette=doc.section(4).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(VanillaPlantHeadTick.cell(palette.get(2,0,2)).head()&&palette.get(2,1,2)==WATER
                        &&VanillaPlantHeadTick.cell(palette.get(6,0,2)).head()
                        &&VanillaPlantHeadTick.cell(palette.get(10,0,2)).head()
                        &&VanillaPlantHeadTick.cell(palette.get(13,0,5)).berries()
                        &&palette.get(8,0,6)==caveBody(false)&&palette.get(2,0,10)==WATER
                        &&palette.get(6,0,10)==AIR&&palette.get(12,0,10)==WATER,
                        "physical growing plant topology and water restoration");
                var lower=doc.section(3).orElseThrow().palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates()).orElseThrow();
                check(lower.get(8,15,6)==head("cave_vines",1,true),"physical new berries at lower tip");
                check(SavedChunkTicks.stockOwner().read(doc.position(),doc.tag()).fluids().stream().anyMatch(t->t.kind()==1),
                        "physical scheduled kelp water work");
            }
            var entities=new ItemEntityAnvil(root.resolve("dimensions/minecraft/overworld/entities")).read(COLUMN);
            check(entities.entities().size()==2,"physical natural kelp and berries");
            System.out.println("native live growing plants: kelp/twisting/weeping/cave shape flags, one nextInt25 each head regeneration, independent/preserved berries, support tick and source water restoration, real drops and suppression, Anvil");
        }finally{try(var paths=Files.walk(temp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
