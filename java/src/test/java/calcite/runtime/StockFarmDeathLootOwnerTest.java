package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.*;
import java.io.*;
import static calcite.game.AuthoritativeMovement.*;

/** Exact native authored loot on the actual previously admitted held farm body. */
public final class StockFarmDeathLootOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID MOB=new UUID(1816,11),PLAYER=new UUID(1,2);
    private static final Vec3 AT=new Vec3(8.5,64.5,8.5),FROM=new Vec3(6,64.5,8.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object expected,Object actual){if(!Objects.equals(expected,actual))throw new AssertionError(expected+" != "+actual);}
    private static long bits(double value){return Double.doubleToRawLongBits(value);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static Snapshot player(){return new Snapshot(new Physics(FROM,ZERO,true,false,false,false,null,false),new Angles(0,0),
            Profile.SURVIVAL,FROM,FROM,ZERO,0,0,0,false,0,true,false);}
    private static CompoundTag saved(String type,int color,boolean shear,boolean fire,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(type));f.put("UUID",LiveItemEntities.uuidTag(MOB));
        f.put("Pos",vec(AT));f.put("Motion",vec(ZERO));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(LiveResidentMobs.type(type).health()));f.put("Air",new ShortTag((short)300));
        f.put("Fire",new ShortTag((short)(fire?12:0)));f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("OnGround",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        if(type.equals("minecraft:sheep")){f.put("Color",new ByteTag((byte)color));f.put("Sheared",new ByteTag((byte)(shear?1:0)));}
        return new CompoundTag(f);
    }
    private static LiveItemEntities boot(LiveItemPhysics physics,ItemEntityAnvil disk,long seed,StockBlockLoot loot,
                   StockLevelRandom random,StockSpawnSettings climate,List<ResidentIdleAmbient.Sound> sounds)throws Exception{
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(seed,0),0));
        owner.bindResidentIdleAmbient(sounds::add);owner.bindStockSlimeDeathLoot(loot,()->random.nextInt(40));
        owner.nativeSlimeRainFacts(()->false,climate,63);
        for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)owner.activate(new ChunkPos(x,z));
        owner.followSnowballs(PLAYER,91,player(),-1,-1);
        return owner;
    }
    private static CompoundTag row(ItemEntityAnvil disk,UUID id)throws Exception{
        return disk.read(C).entities().stream().filter(r->id.equals(EntityUuids.read(r.children().get("UUID")))).findFirst().orElseThrow();
    }
    private static void namedState(SavedRandomSequences sequences,String[] d){
        String key="minecraft:entities/"+d[2];
        var all=((CompoundTag)sequences.packed().children().get("sequences")).children();
        var source=(LongArrayTag)((CompoundTag)all.get(key)).children().get("source");
        eq(true,Arrays.equals(source.value(),new long[]{Long.parseLong(d[12]),Long.parseLong(d[13])}));
        // A sheep child references its root stream, never an extra named stream.
        eq(false,all.keySet().stream().anyMatch(k->k.startsWith("minecraft:entities/sheep/")));
    }
    private static void exercise(Path dir,List<String[]> profile,StockBlockLoot loot,SavedRandomSequences sequences,
                     LiveItemPhysics physics,StockSpawnSettings climate)throws Exception{
        var d=profile.getFirst();String species="minecraft:"+d[2];int color=Integer.parseInt(d[3]);boolean shear=d[4].equals("1"),fire=d[5].equals("1"),silent=d[6].equals("1");
        long base=Long.parseLong(d[7]);var levelRandom=new StockLevelRandom(Long.parseLong(d[8]));
        var disk=new ItemEntityAnvil(dir);
        disk.initializeIfAbsent(C,List.of(saved(species,color,shear,fire,silent)),1,()->{});
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();
        var owner=boot(physics,disk,base,loot,levelRandom,climate,sounds);
        eq(1,owner.mobViews().size());var target=owner.mobTarget(1).orElseThrow();
        eq(true,owner.stockFarmDeathPotential(target));
        eq(Long.parseLong(d[9]),owner.savedResidentAmbientRandomState(MOB).orElseThrow().seed());
        var hit=Objects.requireNonNull(owner.stockPrimaryStrike(target,40,FROM,PLAYER,null,true),"precise farm lethal hit refused");
        eq(true,hit.accepted());eq(true,hit.full());eq(0F,hit.afterHealth());
        eq(Long.parseLong(d[10]),owner.bodyRandomState(MOB).orElseThrow().seed());
        eq(bits(hit.velocity().x()),Long.parseUnsignedLong(d[17]));eq(bits(hit.velocity().y()),Long.parseUnsignedLong(d[18]));eq(bits(hit.velocity().z()),Long.parseUnsignedLong(d[19]));
        eq(Long.parseLong(d[14]),levelRandom.snapshot().seed());namedState(sequences,d);
        eq(silent?0:1,sounds.size());if(!silent)eq(Integer.parseUnsignedInt(d[15]),Float.floatToRawIntBits(sounds.getFirst().pitch()));
        owner.flush(2,()->{});eq(new FloatTag(0),row(disk,MOB).children().get("Health"));
        eq(PLAYER,EntityUuids.read(row(disk,MOB).children().get("last_hurt_by_player")));
        var expectedItems=profile.stream().filter(r->r[0].equals("i")).toList();eq(Integer.parseInt(d[16]),expectedItems.size());eq(expectedItems.size(),owner.views().size());
        for(var r:expectedItems){
            int id=Integer.parseInt(r[2]);UUID uuid=new UUID(Long.parseLong(r[5]),Long.parseLong(r[6]));
            var item=owner.views().stream().filter(v->v.entity()==id).findFirst().orElseThrow();
            eq(uuid,item.uuid());eq(StockItemData.id(r[3]),item.stack().item());eq(Integer.parseInt(r[4]),item.stack().count());eq(AT,item.position());
            eq(Integer.parseUnsignedInt(r[7]),Float.floatToRawIntBits(item.yaw()));
            eq(Long.parseUnsignedLong(r[8]),bits(item.velocity().x()));eq(Long.parseUnsignedLong(r[9]),bits(item.velocity().y()));eq(Long.parseUnsignedLong(r[10]),bits(item.velocity().z()));
            eq(Long.parseLong(r[11]),owner.bodyRandomState(uuid).orElseThrow().seed());
            var physical=row(disk,uuid).children();eq(new ShortTag((short)10),physical.get("PickupDelay"));
            eq(vec(item.velocity()),physical.get("Motion"));
            eq(StockItemData.toSavedPlay(item.stack()),physical.get("Item"));
        }
        var expectedOrbs=profile.stream().filter(r->r[0].equals("o")).toList();
        eq(expectedOrbs.size(),owner.orbViews().size());int xp=0;
        for(var r:expectedOrbs){
            int id=Integer.parseInt(r[2]);UUID uuid=new UUID(Long.parseLong(r[5]),Long.parseLong(r[6]));
            var orb=owner.orbViews().stream().filter(v->v.entity()==id).findFirst().orElseThrow();
            eq(uuid,orb.uuid());eq(Integer.parseInt(r[3]),orb.value());eq(AT,orb.position());eq(Integer.parseUnsignedInt(r[7]),Float.floatToRawIntBits(orb.yaw()));
            eq(Long.parseUnsignedLong(r[8]),bits(orb.velocity().x()));eq(Long.parseUnsignedLong(r[9]),bits(orb.velocity().y()));eq(Long.parseUnsignedLong(r[10]),bits(orb.velocity().z()));
            eq(Long.parseLong(r[11]),owner.bodyRandomState(uuid).orElseThrow().seed());
            int count=1+(int)profile.stream().filter(v->v[0].equals("m")&&Integer.parseInt(v[2])==id).count();xp+=count*orb.value();
            var physical=row(disk,uuid).children();eq(new IntTag(count),physical.get("Count"));eq(vec(orb.velocity()),physical.get("Motion"));
        }
        eq(Integer.parseInt(d[11]),xp);
        var cold=boot(physics,new ItemEntityAnvil(dir),base,loot,levelRandom,climate,new ArrayList<>());
        eq(0F,cold.mobViews().getFirst().health());eq(expectedItems.size(),cold.views().size());eq(expectedOrbs.size(),cold.orbViews().size());
        for(var item:cold.views())eq(vec(item.velocity()),row(disk,item.uuid()).children().get("Motion"));
        for(var orb:cold.orbViews())eq(vec(orb.velocity()),row(disk,orb.uuid()).children().get("Motion"));
        namedState(sequences,d);
    }
    public static void main(String[] args)throws Exception{
        Path jar=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_SERVER_JAR")));
        var registry=PinnedVanillaRegistrySnapshot.load(Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
        var climate=StockSpawnSettings.load(jar);var base=StockBlockLoot.load(jar,registry);
        var all=Files.readAllLines(Path.of(args.length>0?args[0]:"java/src/test/resources/calcite/runtime/stock-farm-death-native.tsv")).stream().map(l->l.split(" ")).toList();
        var profiles=all.stream().filter(r->r[0].equals("d")).toList();
        var tmp=Files.createTempDirectory("stock-farm-death");var worldDir=Files.createDirectory(tmp.resolve("world"));SavedWorldStartTest.setUp(worldDir);
        try(var level=ResidentWaterFallTest.level(0);var held=level.holdSpawn(C)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(C,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))));
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)StockLocalBlockCommandOwnerTest.load(level,new ChunkPos(x,z));
            level.promoteWaitingBodies();level.settleBetweenTicks();
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            var cells=level.editable(C).orElseThrow().world();
            for(int x=0;x<16;x++)for(int z=0;z<16;z++)cells.setBlock(x,63,z,stone);
            var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{});
            var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
                public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
                public void event(BlockPos p,int id,int n){throw new AssertionError();}
                public void sound(BlockPos p,String key){throw new AssertionError();}
                public void blockChanged(BlockPos p){throw new AssertionError();}
            },new Random(0),1,2,false,true,true);
            var rule=new AtomicBoolean(true);
            var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,rule::get);
            physics.residentFluids(new LiveFluidCurrents(play,fluids));
            for(int half=0;half<2;half++)try(var world=SavedWorldStart.open(worldDir)){
                var saved=world.prepareStockRandomSequences();var seq=saved.values();var loot=base.withSequences(saved::values);
                for(var type:List.of("cow","mooshroom","pig","sheep","chicken"))eq(true,loot.stockFarmDeathReady("minecraft:"+type));
                for(int n=half*profiles.size()/2;n<(half+1)*profiles.size()/2;n++){
                    final int id=n;var group=all.stream().filter(r->Integer.parseInt(r[1])==id).toList();
                    try{exercise(tmp.resolve("case-"+id),group,loot,seq,physics,climate);}
                    catch(Throwable t){throw new AssertionError("farm death native profile "+id,t);}
                }
                if(half==1){
                    var before=seq.packed();var row=new LinkedHashMap<>(saved("minecraft:cow",0,false,false,true).children());
                    row.put("DeathLootTable",new StringTag("foreign:unknown"));
                    var disk=new ItemEntityAnvil(tmp.resolve("refused-table"));var raw=new CompoundTag(row);
                    disk.initializeIfAbsent(C,List.of(raw),1,()->{});var o=boot(physics,disk,155,loot,new StockLevelRandom(9876),climate,new ArrayList<>());
                    eq(false,o.stockFarmDeathPotential(o.mobTarget(1).orElseThrow()));
                    eq(null,o.stockPrimaryStrike(o.mobTarget(1).orElseThrow(),40,FROM,PLAYER,null,true));o.flush(2,()->{});
                    eq(List.of(raw),disk.read(C).entities());eq(before,seq.packed());
                    rule.set(false);
                    var noDrops=new ItemEntityAnvil(tmp.resolve("no-drops"));
                    noDrops.initializeIfAbsent(C,List.of(saved("minecraft:cow",0,false,false,true)),1,()->{});
                    var refused=boot(physics,noDrops,155,loot,new StockLevelRandom(9876),climate,new ArrayList<>());
                    eq(0F,refused.stockPrimaryStrike(refused.mobTarget(1).orElseThrow(),40,FROM,PLAYER,null,true).afterHealth());
                    eq(0,refused.views().size());eq(0,refused.orbViews().size());eq(before,seq.packed());rule.set(true);
                }
                saved.checkpoint();eq(false,seq.dirty());
            }
            try(var world=SavedWorldStart.open(worldDir)){
                var sequence=world.prepareStockRandomSequences().values();for(String species:List.of("cow","mooshroom","pig","sheep","chicken"))
                    namedState(sequence,profiles.stream().filter(r->r[2].equals(species)).toList().getLast());
            }
            eq(142,profiles.size());
            System.out.println("142 real adult stock farm melee deaths: native authored loot, body death voice/XP, exact item/orb constructor states and cold saves, two durable named sequence checkpoints, custom table and rule controls");
        }finally{try(var walk=Files.walk(tmp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
