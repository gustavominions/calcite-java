package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Stock recipe dye mixing, level draw only on absence, through actual resident breeding and save. */
public final class ResidentSheepColorTest {
    private static final UUID PARENT=new UUID(53,1),MATE=new UUID(53,2);
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static CompoundTag sheep(UUID id,int color,double x,boolean noAi){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:sheep"),"UUID",LiveItemEntities.uuidTag(id),
                "Color",new ByteTag((byte)color),"Age",new IntTag(0),"InLove",new IntTag(600),
                "Pos",new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(64),new DoubleTag(8))),
                "NoAI",new ByteTag((byte)(noAi?1:0)),"NoGravity",new ByteTag((byte)1),"OnGround",new ByteTag((byte)1)));
    }
    private static Map<String,Tag> saved(ItemEntityAnvil store,UUID id)throws Exception{
        return store.read(COL).entities().stream().filter(r->id.equals(LiveItemEntities.uuid(r.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static StockSheepColors table(Path jar,Path snapshot)throws Exception{
        var catalog=StockCraftingRecipes.load(jar,PinnedVanillaRegistrySnapshot.load(snapshot));
        var compiled=StockSheepColors.compile(catalog);
        // Pinned stock recipe JSON: nine unordered recipes. Independently enumerate all ordered
        // colors, both fallback coin outcomes (including same-color, which still draws).
        int[][] source={{11,13,9},{15,0,7},{11,0,3},{7,0,8},{13,0,5},{10,6,2},{14,4,1},{14,0,6},{11,14,10}};
        int n=0,recipes=0;
        for(int a=0;a<16;a++)for(int b=0;b<16;b++){
            int expected=-1;
            for(var r:source)if(a==r[0]&&b==r[1]||a==r[1]&&b==r[0])expected=r[2];
            eq(compiled.recipe(a,b),expected);eq(StockSheepColors.stock().recipe(a,b),expected);
            if(expected>=0)recipes++;
            for(boolean draw:List.of(false,true)){
                var calls=new AtomicInteger();eq(compiled.mix(a,b,()->{calls.incrementAndGet();return draw;}),
                        expected>=0?expected:draw?a:b);eq(calls.get(),expected>=0?0:1);n++;
            }
        }
        eq(recipes,18);eq(n,512);
        System.out.println("256 ordered dye pairs, 18 matching recipes, 512 mix and draw-count checks");
        return compiled;
    }
    private static Legacy.State breed(Path dir,StockSheepColors colors,int a,int b,boolean result,int wanted,int draws,boolean behaviorOnly)throws Exception{
        var world=new World();var store=new ItemEntityAnvil(dir);
        store.initializeIfAbsent(COL,List.of(sheep(PARENT,a,4,false),sheep(MATE,b,5,true)),0,()->{});
        var owner=new LiveItemEntities(world,store,new StockEntityIds(),UUID::randomUUID);
        owner.bindBodySeeds(new RegionCounters.Seeds(16831L,0),()->0L);
        var calls=new AtomicInteger();
        if(!behaviorOnly)owner.sheepColors(colors,()->{calls.incrementAndGet();return result;});
        owner.activate(COL);
        int tick=0;while(owner.mobViews().size()==2&&tick<70)owner.tick(List.of(COL),++tick,2);
        eq(tick,59);var child=owner.mobViews().stream().filter(m->m.baby()).findFirst().orElseThrow();
        if(wanted>=0)eq(child.color(),wanted);owner.flush(tick,()->{});
        eq(saved(store,child.uuid()).get("Color"),new ByteTag((byte)child.color()));
        eq(saved(store,child.uuid()).get("Age"),new IntTag(-24000));
        eq(saved(store,PARENT).get("InLove"),new IntTag(0));eq(saved(store,MATE).get("InLove"),new IntTag(0));
        eq(saved(store,PARENT).get("Age"),new IntTag(5999));eq(saved(store,MATE).get("Age"),new IntTag(5999));
        if(!behaviorOnly)eq(calls.get(),draws);
        var reopen=new LiveItemEntities(world,new ItemEntityAnvil(dir),new StockEntityIds(),UUID::randomUUID);
        reopen.activate(COL);
        eq(reopen.mobViews().stream().filter(m->m.uuid().equals(child.uuid())).findFirst().orElseThrow().color(),child.color());
        return owner.bodyRandomState(PARENT).orElseThrow();
    }
    private static void levelStream(StockSheepColors colors)throws Exception{
        try(var level=TicketedStockReadinessTest.level();
                var simulation=new TicketedStockSimulation(level,calcite.world.LevelData.parse(new CompoundTag(Map.of())),
                        calcite.world.SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                    public void block(ScheduledBlockTicks.Owned tick){}
                    public void fluid(ScheduledBlockTicks.Owned tick){}
                    public void save(calcite.game.BlockPos.ChunkPos c,calcite.world.SavedChunkTicks.Queues q,long time){}
                })){
            var actual=new Legacy(917);var expected=new Legacy(917);
            simulation.bindRandomTicks(()->3,actual);expected.nextInt();
            java.util.function.BooleanSupplier random=simulation::nextSheepColor;
            eq(colors.mix(10,6,random),2);eq(actual.snapshot(),expected.snapshot());
            eq(colors.mix(7,12,random),expected.nextBoolean()?7:12);eq(actual.snapshot(),expected.snapshot());
            eq(colors.mix(4,4,random),4);expected.nextBoolean();eq(actual.snapshot(),expected.snapshot());
            // The callback reads the same actual owner after the world's stream is rebound.
            actual=new Legacy(311);expected=new Legacy(311);simulation.bindRandomTicks(()->0,actual);expected.nextInt();
            eq(colors.mix(7,12,random),expected.nextBoolean()?7:12);eq(actual.snapshot(),expected.snapshot());
        }
        System.out.println("actual simulation level random: recipe no draw, missing/equal one coin, rebind retains owner stream");
    }
    public static void main(String[] args)throws Exception{
        var dir=Files.createTempDirectory("resident-sheep-color");
        try{
            if(args.length>0){
                var recipe=breed(dir.resolve("recipe"),null,10,6,true,2,0,true);
                eq(breed(dir.resolve("unmatched"),null,7,12,true,-1,0,true),recipe);
                return;
            }
            String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(jar==null)jar=System.getenv("CALCITE_TEST_SERVER_JAR");
            String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            if(jar==null||registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_JIGSAW_BUNDLE or CALCITE_TEST_SERVER_JAR, and CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
            var colors=table(Path.of(jar),Path.of(registry));levelStream(colors);
            var state=breed(dir.resolve("magenta"),colors,10,6,true,2,0,false);
            eq(breed(dir.resolve("same"),colors,4,4,false,4,1,false),state);
            eq(breed(dir.resolve("coin-a"),colors,7,12,true,7,1,false),state);
            eq(breed(dir.resolve("coin-b"),colors,7,12,false,12,1,false),state);
            eq(breed(dir.resolve("cyan"),colors,11,13,false,9,0,false),state);
            System.out.println("five actual Anvil births, no parental RNG divergence, exact saved/reopened coat + cooldown");
        }finally{try(var files=Files.walk(dir)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
