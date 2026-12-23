package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.game.PlayerInventory.Equipment;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import calcite.world.WorldgenRandom.Legacy;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native Mob.burnUndead, Shown.Wore and stock armor Unbreaking: real saved body, paired viewers. */
public final class ResidentZombieHelmetTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID UUID_=new UUID(94,1);
    private static final Vec3 POS=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static long mix(long z){z=(z^(z>>>30))*0xbf58476d1ce4e5b9L;z=(z^(z>>>27))*0x94d049bb133111ebL;return z^(z>>>31);}
    private static long seed(boolean wear){
        for(long b=0;b<100000;b++){
            var r=new Random(mix(b^1));r.nextLong();r.nextLong();r.nextFloat();
            if(r.nextFloat()*30F<1.2F&&(r.nextInt(2)!=0)==wear)return b;
        }
        throw new AssertionError("fixture seed");
    }
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World{
        boolean rain,wet;int sky=15;
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("NoAI moved");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public boolean residentInWater(Aabb b){return wet;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
        public int light(BlockPos p,boolean isSky){return isSky?sky:15;}
        public boolean mobDrops(){return false;}
    }
    private static CompoundTag row(String name,int damage,int unbreaking,boolean unbreakable,boolean noDamage){
        var head=new LinkedHashMap<String,Tag>();head.put("id",new StringTag("minecraft:"+name));head.put("count",new IntTag(1));
        var patch=new LinkedHashMap<String,Tag>();
        if(damage>0)patch.put("minecraft:damage",new IntTag(damage));
        if(unbreaking>0)patch.put("minecraft:enchantments",new CompoundTag(Map.of("minecraft:unbreaking",new IntTag(unbreaking))));
        if(unbreakable)patch.put("minecraft:unbreakable",new CompoundTag(Map.of()));
        if(noDamage)patch.put("!minecraft:damage",new CompoundTag(Map.of()));
        if(!patch.isEmpty())head.put("components",new CompoundTag(patch));
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:zombie"));f.put("UUID",LiveItemEntities.uuidTag(UUID_));
        f.put("Pos",new ListTag(6,List.of(new DoubleTag(POS.x()),new DoubleTag(POS.y()),new DoubleTag(POS.z()))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Health",new FloatTag(20));f.put("Fire",new ShortTag((short)0));
        f.put("equipment",new CompoundTag(Map.of("head",new CompoundTag(head),
                "mainhand",new CompoundTag(Map.of("id",new StringTag("minecraft:stick"),"count",new IntTag(1))))));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(ItemEntityAnvil store,World world,StockSpawnSettings settings,boolean wear)throws Exception{
        var o=new LiveItemEntities(world,store,new StockEntityIds(),UUID::randomUUID);
        o.bindBodySeeds(new RegionCounters.Seeds(seed(wear),0),()->0L);
        o.spawnSettings(settings);o.spawnRules(()->false,()->false);o.skyDarkening(()->0);o.spawnLight("minecraft:overworld",()->false);
        o.sunBurning(()->true);o.residentRain(p->world.rain);o.activate(COL);return o;
    }
    private static Stack head(LiveItemEntities owner){
        return owner.mobViews().getFirst().equipment().stream().filter(s->s.kind()==Equipment.HEAD).map(PlayEquipmentPackets.Slot::stack).findFirst().orElse(null);
    }
    private static int damage(Stack item){
        if(item==null)return -1;
        var d=ScalarItemStacks.builtin().effective(item,Component.DAMAGE);
        return d instanceof NumberValue n?n.value():0;
    }
    private static void scene(Path path,StockSpawnSettings settings,String name,int before,int unbreaking,boolean unbreakable,
                              boolean noDamage,boolean wet,boolean rain,boolean shade,boolean wear,float levelFloat,boolean baseline)throws Exception{
        var world=new World();world.wet=wet;world.rain=rain;world.sky=shade?0:15;
        var store=new ItemEntityAnvil(path);var row=row(name,before,unbreaking,unbreakable,noDamage);
        store.initializeIfAbsent(COL,List.of(row),0,()->{});
        var o=owner(store,world,settings,wear);var actual=head(o);if(actual==null)throw new AssertionError("head projection "+name);
        var codec=ScalarItemStacks.builtin();
        var draws=new AtomicInteger();if(!baseline)o.sunWearRandom(()->{draws.incrementAndGet();return levelFloat;});
        var expected=Legacy.fromState(o.bodyRandomState(UUID_).orElseThrow());
        eq(expected.nextFloat()*30F<1.2F,true);
        boolean damageable=codec.effective(actual,Component.MAX_DAMAGE) instanceof NumberValue
                &&codec.effective(actual,Component.DAMAGE)!=null&&codec.effective(actual,Component.UNBREAKABLE)==null;
        boolean change=false,broken=false;int calls=0;
        if(!wet&&!rain&&!shade&&damageable&&expected.nextInt(2)==1){
            if(unbreaking>0){calls++;change=levelFloat>=(2F+2F*(unbreaking-1))/(10F+5F*(unbreaking-1));}
            else change=true;
            if(change)broken=before+1>=((NumberValue)codec.effective(actual,Component.MAX_DAMAGE)).value();
        }
        int wanted=broken?-1:before+(change?1:0);
        o.tick(List.of(COL),1,2);eq(damage(head(o)),wanted);
        eq(o.bodyRandomState(UUID_).orElseThrow(),expected.snapshot());
        if(!baseline)eq(draws.get(),calls);
        o.flush(1,()->{});
        var fields=store.read(COL).entities().getFirst().children();
        eq(fields.get("Fire"),new ShortTag((short)0)); // broken still protects this tick
        var gear=(CompoundTag)fields.get("equipment");eq(gear.children().get("mainhand"),((CompoundTag)row.children().get("equipment")).children().get("mainhand"));
        if(broken)eq(gear.children().containsKey("head"),false);
        else eq(damage(StockItemData.fromSavedPlay((CompoundTag)gear.children().get("head")).stack()),wanted);
        var opened=owner(new ItemEntityAnvil(path),world,settings,wear);eq(damage(head(opened)),wanted);
        if(broken){
            var hit=o.prepareMobStrike(o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow(),7.5F,new Vec3(7,64,8),new UUID(2,3));
            Objects.requireNonNull(hit).run();
            eq(o.mobViews().getFirst().health(),20F-CombatRules.afterArmor(7.5F,2F,0F));
        }
    }
    private static void packets(Path path,StockSpawnSettings settings,PinnedVanillaRegistrySnapshot registry)throws Exception{
        var store=new ItemEntityAnvil(path);store.initializeIfAbsent(COL,List.of(row("iron_helmet",164,0,false,false)),0,()->{});
        var world=new World();var o=owner(store,world,settings,true);
        int id=o.mobViews().getFirst().entity();var first=new LiveResidentMobTracker(registry);var second=new LiveResidentMobTracker(registry);
        var initial=first.refresh(o.mobViews(),o.mobDeaths(),POS,c->true);
        eq(Arrays.equals(initial.getLast(),PlayEquipmentPackets.write(id,o.mobViews().getFirst().equipment())),true);
        second.refresh(o.mobViews(),o.mobDeaths(),POS,c->true);
        var broken=PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(id,(byte)49));
        var clear=PlayEquipmentPackets.write(id,List.of(new PlayEquipmentPackets.Slot(Equipment.HEAD,null)));
        o.tick(List.of(COL),1,2);
        for(var t:List.of(first,second)){
            var frames=t.refresh(o.mobViews(),o.mobDeaths(),POS,c->true);
            eq(frames.stream().anyMatch(p->Arrays.equals(p,broken)),true);
            eq(frames.stream().anyMatch(p->Arrays.equals(p,clear)),false);
            eq(t.refresh(o.mobViews(),o.mobDeaths(),POS,c->true).size(),0);
        }
        var newcomer=new LiveResidentMobTracker(registry);
        eq(Arrays.equals(newcomer.refresh(o.mobViews(),o.mobDeaths(),POS,c->true).getLast(),
                PlayEquipmentPackets.write(id,o.mobViews().getFirst().equipment())),true);
        eq(newcomer.refresh(o.mobViews(),o.mobDeaths(),POS,c->true).size(),0);
        o.tick(List.of(COL),2,2);
        for(var t:List.of(first,second)){
            var frames=t.refresh(o.mobViews(),o.mobDeaths(),POS,c->true);
            eq(frames.stream().anyMatch(p->Arrays.equals(p,clear)),true);
            eq(frames.stream().anyMatch(p->Arrays.equals(p,broken)),false);
        }
        eq(newcomer.refresh(o.mobViews(),o.mobDeaths(),POS,c->true).stream().anyMatch(p->Arrays.equals(p,clear)),false);
        int tick=2;while((o.mobViews().getFirst().sharedFlags()&1)==0&&tick<400)o.tick(List.of(COL),++tick,2);
        eq((o.mobViews().getFirst().sharedFlags()&1)!=0,true);o.flush(tick,()->{});
        eq(store.read(COL).entities().getFirst().children().get("Fire"),new ShortTag((short)160));
    }
    private static void levelStream()throws Exception{
        try(var level=TicketedStockReadinessTest.level();
            var sim=new TicketedStockSimulation(level,LevelData.parse(new CompoundTag(Map.of())),
                    SavedWorldClocks.load(Optional.empty()),new TicketedStockSimulation.Hooks(){
                public void block(ScheduledBlockTicks.Owned t){}public void fluid(ScheduledBlockTicks.Owned t){}
                public void save(calcite.game.BlockPos.ChunkPos c,SavedChunkTicks.Queues q,long time){}
            })){
            var a=new Legacy(22);var e=new Legacy(22);sim.bindRandomTicks(()->3,a);e.nextInt();
            eq(sim.nextSunWearFloat(),e.nextFloat());eq(sim.nextSheepColor(),e.nextBoolean());eq(a.snapshot(),e.snapshot());
            a=new Legacy(291);e=new Legacy(291);sim.bindRandomTicks(()->0,a);e.nextInt();eq(sim.nextSunWearFloat(),e.nextFloat());eq(a.snapshot(),e.snapshot());
        }
    }
    public static void main(String[] args)throws Exception{
        String jar=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");if(jar==null)jar=System.getenv("CALCITE_TEST_SERVER_JAR");
        String registry=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(jar==null||registry==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_JIGSAW_BUNDLE and CALCITE_TEST_REGISTRY_SNAPSHOT");return;}
        var settings=StockSpawnSettings.load(Path.of(jar));var root=Files.createTempDirectory("resident-zombie-helmet");
        try{
            if(args.length>0){scene(root,settings,"iron_helmet",164,0,false,false,false,false,false,true,0,true);return;}
            int n=0;
            for(String name:List.of("leather_helmet","copper_helmet","chainmail_helmet","golden_helmet","iron_helmet",
                    "diamond_helmet","netherite_helmet","turtle_helmet")){
                var s=new Stack(StockItemData.id("minecraft:"+name),1,List.of());
                int most=((NumberValue)ScalarItemStacks.builtin().effective(s,Component.MAX_DAMAGE)).value();
                for(int before:new int[]{0,most-1})for(boolean wear:List.of(false,true))
                    scene(root.resolve("case"+n++),settings,name,before,0,false,false,false,false,false,wear,0,false);
            }
            for(int unbreaking=1;unbreaking<=3;unbreaking++){
                float p=(2F+2F*(unbreaking-1))/(10F+5F*(unbreaking-1));
                for(float r:new float[]{Math.nextDown(p),p,Math.nextUp(p)})
                    scene(root.resolve("case"+n++),settings,"iron_helmet",164,unbreaking,false,false,false,false,false,true,r,false);
            }
            scene(root.resolve("case"+n++),settings,"iron_helmet",164,0,true,false,false,false,false,true,0,false);
            scene(root.resolve("case"+n++),settings,"iron_helmet",0,0,false,true,false,false,false,true,0,false);
            for(int i=0;i<3;i++)scene(root.resolve("case"+n++),settings,"iron_helmet",164,0,false,false,i==0,i==1,i==2,true,0,false);
            packets(root.resolve("packets"),settings,PinnedVanillaRegistrySnapshot.load(Path.of(registry)));levelStream();
            System.out.println(n+" physical Anvil helmet cases, body+level RNG, exact f32 Unbreaking, post-break armor, paired event49 then head clear and late viewer, restart");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
