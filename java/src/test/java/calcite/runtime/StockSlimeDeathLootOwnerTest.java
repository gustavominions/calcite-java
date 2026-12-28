package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.io.*;
import static calcite.game.AuthoritativeMovement.*;
import static calcite.runtime.StockSavedSlimeOwnerTest.*;

/** Authenticated root loot, named saved RNG, level XP pick and exact real constructors. */
public final class StockSlimeDeathLootOwnerTest {
    private static final UUID PLAYER=new UUID(111,33),OLD_ORB=new UUID(111,34);
    private static Snapshot player(){var at=new Vec3(11,64,8.5);return new Snapshot(
            new Physics(at,SavedBodyMotion.REST,true,false,false,false,null,false),new Angles(0,0),Profile.SURVIVAL,
            at,at,SavedBodyMotion.REST,0,0,0,false,0,true,false);}
    private static long bits(double x){return Double.doubleToRawLongBits(x);}
    private static CompoundTag oldOrb(){
        return new CompoundTag(Map.ofEntries(Map.entry("id",new StringTag("minecraft:experience_orb")),Map.entry("UUID",LiveItemEntities.uuidTag(OLD_ORB)),
                Map.entry("Pos",vec(POS)),Map.entry("Motion",vec(SavedBodyMotion.REST)),Map.entry("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0)))),
                Map.entry("Age",new ShortTag((short)42)),Map.entry("Count",new IntTag(2)),Map.entry("Value",new ShortTag((short)1)),
                Map.entry("Health",new ShortTag((short)5)),Map.entry("OnGround",new ByteTag((byte)0)),Map.entry("Invulnerable",new ByteTag((byte)0)),
                Map.entry("Fire",new ShortTag((short)-1)),Map.entry("Air",new ShortTag((short)300)),Map.entry("PortalCooldown",new IntTag(0)),
                Map.entry("fall_distance",new DoubleTag(0))));
    }
    private static CompoundTag rowById(ItemEntityAnvil disk,UUID id)throws Exception{
        return disk.read(C).entities().stream().filter(r->id.equals(EntityUuids.read(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void state(SavedRandomSequences seq,String[] row){
        var all=((CompoundTag)seq.packed().children().get("sequences")).children();
        eq(all.keySet(),Set.of("minecraft:entities/slime"));
        var tag=(LongArrayTag)((CompoundTag)all.get("minecraft:entities/slime")).children().get("source");
        eq(Arrays.equals(tag.value(),new long[]{Long.parseLong(row[6]),Long.parseLong(row[7])}),true);
    }
    private static LiveItemEntities boot(LiveItemPhysics physics,ItemEntityAnvil disk,AtomicInteger ids,long seed,
                  StockBlockLoot loot,StockLevelRandom random,List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var owner=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
        owner.bindResidentIdleAmbient(sounds::add);
        owner.bindStockSlimeDeathLoot(loot,()->random.nextInt(40));
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)owner.activate(new ChunkPos(x,z));
        return owner;
    }
    private static void exercise(Path root,List<String[]> rows,StockBlockLoot loot,SavedRandomSequences sequence)throws Exception{
        var d=rows.getFirst();int size=Integer.parseInt(d[2]);long base=Long.parseLong(d[3]);var levelRandom=new StockLevelRandom(Long.parseLong(d[4]));
        int count=Integer.parseInt(d[5]);boolean existing=Boolean.parseBoolean(d[11]);
        var f=new LinkedHashMap<>(row(size,true,false).children());
        f.remove("Invulnerable");f.put("wasOnGround",new ByteTag((byte)1));f.put("Motion",vec(SavedBodyMotion.REST));
        f.put("PersistenceRequired",new ByteTag((byte)1));
        var inputs=new ArrayList<CompoundTag>();inputs.add(new CompoundTag(f));if(existing)inputs.add(oldOrb());
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(C,inputs,0,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var ids=new AtomicInteger();
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            level.promoteWaitingBodies();level.settleBetweenTicks();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cells=level.editable(C).orElseThrow().world();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,63,z,stone);
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var liquids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,true,true);
            physics.residentFluids(new LiveFluidCurrents(play,liquids));
            var o=boot(physics,disk,ids,base,loot,levelRandom,sounds);
            eq(o.mobViews().size(),1);eq(ids.get(),existing?2:1);
            o.followSnowballs(PLAYER,111,player(),-1,-1);
            var strike=o.prepareMobStrike(o.mobTarget(1).orElseThrow(),size*size,player().position(),PLAYER);
            if(strike==null)throw new AssertionError("ordinary slime drop strike refused");
            strike.run();eq(o.mobViews().getFirst().health(),0F);
            state(sequence,d);eq(levelRandom.snapshot().seed(),Long.parseLong(d[8]));
            eq(o.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(d[10]));
            eq(Float.floatToRawIntBits(sounds.getFirst().pitch()),Integer.parseUnsignedInt(d[9]));
            eq(o.views().size(),count==0?0:1);o.flush(0,()->{});
            var itemRows=rows.stream().filter(r->r[0].equals("i")).toList();
            for(var r:itemRows){
                var item=o.views().getFirst();eq(item.entity(),Integer.parseInt(r[2]));eq(item.uuid(),new UUID(Long.parseLong(r[3]),Long.parseLong(r[4])));
                eq(item.stack().item(),StockItemData.id("minecraft:slime_ball"));eq(item.stack().count(),count);eq(item.position(),POS);
                eq(Float.floatToRawIntBits(item.yaw()),Integer.parseUnsignedInt(r[5]));
                eq(bits(item.velocity().x()),Long.parseUnsignedLong(r[6]));eq(bits(item.velocity().y()),Long.parseUnsignedLong(r[7]));
                eq(bits(item.velocity().z()),Long.parseUnsignedLong(r[8]));eq(o.bodyRandomState(item.uuid()).orElseThrow().seed(),Long.parseLong(r[9]));
                var tag=rowById(disk,item.uuid()).children();eq(tag.get("PickupDelay"),new ShortTag((short)10));eq(tag.get("Motion"),vec(item.velocity()));
            }
            var orbRows=rows.stream().filter(r->r[0].equals("o")).toList();eq(o.orbViews().size(),orbRows.size()+(existing?1:0));
            for(var r:orbRows){
                int id=Integer.parseInt(r[2]);var orb=o.orbViews().stream().filter(v->v.entity()==id).findFirst().orElseThrow();
                eq(orb.uuid(),new UUID(Long.parseLong(r[5]),Long.parseLong(r[6])));eq(orb.value(),Integer.parseInt(r[3]));eq(orb.position(),POS);
                eq(Float.floatToRawIntBits(orb.yaw()),Integer.parseUnsignedInt(r[7]));eq(bits(orb.velocity().x()),Long.parseUnsignedLong(r[8]));
                eq(bits(orb.velocity().y()),Long.parseUnsignedLong(r[9]));eq(bits(orb.velocity().z()),Long.parseUnsignedLong(r[10]));
                eq(o.bodyRandomState(orb.uuid()).orElseThrow().seed(),Long.parseLong(r[11]));
                int added=(int)rows.stream().filter(a->a[0].equals("m")&&Integer.parseInt(a[2])==id).count();
                eq(rowById(disk,orb.uuid()).children().get("Count"),new IntTag(1+added));
            }
            if(existing){var tag=rowById(disk,OLD_ORB).children();eq(tag.get("Count"),new IntTag(3));eq(tag.get("Age"),new ShortTag((short)0));}
            // All actual rewards remain present during the corpse turns. Slimes
            // neither pick up the ball nor treat loose items/orbs as push peers.
            for(int t=1;t<20;t++){
                o.tick(List.of(C),t,2);o.flush(t,()->{});
                eq(o.mobViews().size(),1);
                eq(rowById(disk,ID).children().get("DeathTime"),new ShortTag((short)t));
                eq(o.bodyRandomState(ID).orElseThrow().seed(),Long.parseLong(d[10]));
            }
            o.tick(List.of(C),20,2);o.flush(20,()->{});
            eq(o.mobDeaths(),List.of(new LiveResidentMobs.Death(1,ID)));
            var children=rows.stream().filter(r->r[0].equals("c")).toList();eq(o.mobViews().size(),children.size());
            for(int n=0;n<children.size();n++){
                var r=children.get(n);var mob=o.mobViews().get(n);
                eq(mob.entity(),Integer.parseInt(r[2]));eq(mob.uuid(),new UUID(Long.parseLong(r[3]),Long.parseLong(r[4])));
                eq(Float.floatToRawIntBits(mob.yaw()),Integer.parseUnsignedInt(r[5]));
                eq(bits(mob.position().x()),Long.parseUnsignedLong(r[6]));eq(bits(mob.position().z()),Long.parseUnsignedLong(r[7]));
                eq(mob.position().y(),64.5);eq(mob.slimeSize(),size/2);eq(o.bodyRandomState(mob.uuid()).orElseThrow().seed(),Long.parseLong(r[8]));
                eq(rowById(disk,mob.uuid()).children().get("Size"),new IntTag(size/2-1));
            }
            var cold=boot(physics,new ItemEntityAnvil(root),new AtomicInteger(),base,loot,levelRandom,new ArrayList<>());
            eq(cold.mobViews().size(),children.size());eq(cold.views().size(),o.views().size());eq(cold.orbViews().size(),o.orbViews().size());
            state(sequence,d);eq(levelRandom.snapshot().seed(),Long.parseLong(d[8]));
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("slime-death-loot");
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var base=StockBlockLoot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SERVER_JAR"))),registry);
        var worldDir=Files.createDirectory(root.resolve("world"));SavedWorldStartTest.setUp(worldDir);
        try(var reader=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockSlimeDeathLootOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-death-loot-source.tsv"))))){
            var all=reader.lines().map(l->l.split(" ")).toList();
            for(int half=0;half<2;half++)try(var world=SavedWorldStart.open(worldDir)){
                var saved=world.prepareStockRandomSequences();var seq=saved.values();var loot=base.withSequences(saved::values);
                eq(loot.stockSlimeDeathReady(),true);eq(world.commandSeed(),42L);
                for(int i=half*6;i<(half+1)*6;i++){
                    final int caseId=i;var rows=all.stream().filter(r->Integer.parseInt(r[1])==caseId).toList();
                    try{exercise(root.resolve("case-"+i),rows,loot,seq);}catch(Throwable t){throw new AssertionError("stock loot case "+i,t);}
                }
                if(half==1){
                    try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(StockSlimeDeathLootOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-slime-active-loot-split-source.tsv"))))){
                        var rows=r.lines().map(l->l.split(" ")).toList();
                        var sequenceBefore=seq.packed();
                        StockSlimeActiveSplitOwnerTest.exercise(root.resolve("active-size4"),4,155,rows,registry,null,null,loot,new StockLevelRandom(9876));
                        eq(seq.packed(),sequenceBefore);
                    }
                }
                saved.checkpoint();eq(seq.dirty(),false);
            }
            try(var reopened=SavedWorldStart.open(worldDir)){state(reopened.prepareStockRandomSequences().values(),all.stream().filter(r->r[0].equals("d")).toList().getLast());}
        }finally{try(var s=Files.walk(root)){for(var p:s.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        System.out.println("13 activated stock slime deaths including full active size4 split/group travel, named loot and exact level XP picks, existing/fresh merge, physical drop and child bodies; two durable sequence checkpoints");
    }
}
