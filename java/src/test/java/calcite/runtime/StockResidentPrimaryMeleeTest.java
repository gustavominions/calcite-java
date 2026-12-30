package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Native actual Mob.hurt and sweep push, on real held entity-column saves. */
public final class StockResidentPrimaryMeleeTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID VICTIM=new UUID(7,2),PLAYER=new UUID(1,2);
    private static final Vec3 AT=new Vec3(8,65,8),FROM=new Vec3(6,65,7);
    private static final List<String> TYPES=List.of("cow","zombie","blaze","pig","sheep","chicken","mooshroom");
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag row(String name,boolean inv,int resistance,boolean ground){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+name));f.put("UUID",LiveItemEntities.uuidTag(VICTIM));f.put("Pos",vec(AT));
        f.put("Motion",vec(new Vec3(.125,.0625,-.25)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("Invulnerable",new ByteTag((byte)(inv?1:0)));f.put("OnGround",new ByteTag((byte)(ground?1:0)));
        f.put("Health",new FloatTag(LiveResidentMobs.type("minecraft:"+name).health()));
        f.put("attributes",new ListTag(10,List.of(new CompoundTag(Map.of("id",new StringTag("minecraft:knockback_resistance"),
                "base",new DoubleTag(new double[]{0,.455,1}[resistance]))))));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(LiveItemPhysics physics,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(physics,disk,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.activate(COL);return o;
    }
    static void run(Path tmp,Path nativeFile,PinnedVanillaRegistrySnapshot registry)throws Exception{
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,null,false,false);
            ItemEntityAnvil disk=null;LiveItemEntities o=null;LiveResidentMobTracker tracker=null;int profiles=0,accepted=0,full=0,turns=0;
            for(var line:Files.readAllLines(nativeFile)){
                var v=line.split(" ");int species=Integer.parseInt(v[0]),inv=Integer.parseInt(v[1]),res=Integer.parseInt(v[2]),ground=Integer.parseInt(v[3]),sweep=Integer.parseInt(v[4]),turn=Integer.parseInt(v[5]);
                if(turn==0){
                    disk=new ItemEntityAnvil(tmp.resolve("p"+profiles++));
                    disk.initializeIfAbsent(COL,List.of(row(TYPES.get(species),inv==1,res,ground==1)),1,()->{});
                    o=owner(physics,disk);tracker=new LiveResidentMobTracker(registry);
                    tracker.refresh(o.mobViews(),o.mobDeaths(),AT,c->true);
                }
                var target=o.mobTarget(o.mobViews().getFirst().entity()).orElseThrow();
                var result=Objects.requireNonNull(o.stockPrimaryStrike(target,new float[]{1,1,3,40}[turn],FROM,PLAYER,null),line);
                eq(Boolean.parseBoolean(v[6]),result.accepted());eq(Boolean.parseBoolean(v[7]),result.full());
                if(result.accepted()){
                    accepted++;if(result.full())full++;eq(true,tracker.primaryStrike(result));
                    if(sweep==1)o.stockResidentSweepPush(target,83.25F);
                }
                var now=o.mobViews().getFirst();
                eq(Integer.parseUnsignedInt(v[8]),Float.floatToRawIntBits(now.health()));
                eq(Integer.parseInt(v[10]),o.residentDamageCooldown(VICTIM));
                eq(Integer.parseInt(v[15]),o.residentIdleTicks(VICTIM));
                eq(Long.parseUnsignedLong(v[12]),Double.doubleToRawLongBits(now.velocity().x()));
                eq(Long.parseUnsignedLong(v[13]),Double.doubleToRawLongBits(now.velocity().y()));
                eq(Long.parseUnsignedLong(v[14]),Double.doubleToRawLongBits(now.velocity().z()));
                o.flush(turn+1,()->{});
                var saved=disk.read(COL).entities().getFirst().children();
                eq(new FloatTag(now.health()),saved.get("Health"));eq(vec(now.velocity()),saved.get("Motion"));
                eq(Short.parseShort(v[9]),saved.get("HurtTime") instanceof ShortTag h?h.value():(short)0);
                int memory=Integer.parseInt(v[11]);
                eq(memory>0?new IntTag(memory):null,saved.get("last_hurt_by_player_memory_time"));
                eq(memory>0?PLAYER:null,EntityUuids.read(saved.get("last_hurt_by_player")));
                for(var packet:tracker.refresh(o.mobViews(),o.mobDeaths(),AT,c->true)){
                    var name=PacketRegistry.name(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,new PacketReader(packet).varInt());
                    if(name.equals("entity_event")){
                        var event=PlayJoinBootstrap.readEntityEvent(packet);
                        if(event.event()==2||event.event()==3)throw new AssertionError("duplicate unproved status "+event);
                    }
                }
                if(turn==3){
                    var cold=owner(physics,disk).mobViews().getFirst();
                    eq(now.health(),cold.health());eq(now.velocity(),cold.velocity());
                    eq(now.uuid(),cold.uuid());eq(now.ground(),cold.ground());
                }
                turns++;
            }
            // A real active resident's prior positive noAction counter:
            // the cooldown-refused Ordinary hurt resets it too, whereas
            // permanent Invulnerable returns before that native reset.
            for(boolean immune:List.of(false,true)){
                var fields=new LinkedHashMap<>(row("cow",immune,0,false).children());
                fields.put("NoAI",new ByteTag((byte)0));fields.put("Motion",vec(new Vec3(0,0,0)));
                var activeDisk=new ItemEntityAnvil(tmp.resolve("active-"+immune));
                activeDisk.initializeIfAbsent(COL,List.of(new CompoundTag(fields)),1,()->{});
                var active=owner(physics,activeDisk);
                active.tick(List.of(COL),1,2);
                int idle=active.residentIdleTicks(VICTIM);if(idle<=0)throw new AssertionError("no actual positive idle");
                var target=active.mobTarget(active.mobViews().getFirst().entity()).orElseThrow();
                var first=Objects.requireNonNull(active.stockPrimaryStrike(target,1,FROM,PLAYER,null));
                eq(!immune,first.accepted());eq(immune?idle:0,active.residentIdleTicks(VICTIM));
                if(!immune){
                    active.tick(List.of(COL),2,2);
                    if(active.residentIdleTicks(VICTIM)<=0)throw new AssertionError("no cooldown body idle");
                    var again=active.mobTarget(active.mobViews().getFirst().entity()).orElseThrow();
                    eq(false,Objects.requireNonNull(active.stockPrimaryStrike(again,1,FROM,PLAYER,null)).accepted());
                    eq(0,active.residentIdleTicks(VICTIM));
                }
                active.flush(3,()->{});
                eq(new FloatTag(immune?10:9),activeDisk.read(COL).entities().getFirst().children().get("Health"));
            }
            var foreign=new LinkedHashMap<>(row("cow",false,0,false).children());
            foreign.put("equipment",new CompoundTag(Map.of("head",new CompoundTag(Map.of("id",new StringTag("foreign:unknown"),"count",new IntTag(1))))));
            var refusedDisk=new ItemEntityAnvil(tmp.resolve("unknown-gear"));
            var original=new CompoundTag(foreign);refusedDisk.initializeIfAbsent(COL,List.of(original),1,()->{});
            var refused=owner(physics,refusedDisk);var target=refused.mobTarget(refused.mobViews().getFirst().entity()).orElseThrow();
            eq(null,refused.stockPrimaryStrike(target,1,FROM,PLAYER,null));refused.flush(2,()->{});
            eq(List.of(original),refusedDisk.read(COL).entities());
            eq(168,profiles);eq(672,turns);eq(252,accepted);eq(84,full);
            System.out.println("native actual resident hurt + followup sweep: "+profiles+" physical cold profiles, "+turns+" decisions, "+accepted+" accepted and "+full+" whole; source credit, cooldown, idle reset, exact vectors, no stale generic event");
        }
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-resident-primary");
        try{
            Path refs=args.length>1?Path.of(args[1]):Path.of("java/src/test/resources/calcite/runtime/stock-resident-primary-melee-native.tsv");
            run(root,refs,PinnedVanillaRegistrySnapshot.load(Path.of(args[0])));
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
