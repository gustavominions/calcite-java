package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PacketReader;
import calcite.wire.PlayHeldInputPackets;
import calcite.wire.PlayCombatPackets;
import calcite.game.MovementCollisionWorld;
import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.AuthoritativeMovement;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockGroundZombieStrikeOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,1),PLAYER=new UUID(3171,100);
    private static final Vec3 START=new Vec3(8.5,64,8.5),ZERO=new Vec3(0,0,0);
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:zombie"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));f.put("Motion",vec(new Vec3(0,-0.0784000015258789,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(20));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("OnGround",new ByteTag((byte)1));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("PortalCooldown",new IntTag(0));f.put("fall_distance",new DoubleTag(0));
        f.put("AbsorptionAmount",new FloatTag(0));f.put("current_impulse_context_reset_grace_time",new IntTag(0));
        f.put("CanPickUpLoot",new ByteTag((byte)0));f.put("PersistenceRequired",new ByteTag((byte)1));
        f.put("LeftHanded",new ByteTag((byte)0));return new CompoundTag(f);
    }
    private static AuthoritativeMovement victim(Vec3 at){
        var shape=new MovementCollisionWorld.Geometry(){
            public List<BodyKinematics.Contact> blocks(Snapshot state,Aabb area,MovementCollisionWorld.Query q){return List.of();}
            public boolean isAir(Snapshot state,BlockPos p){return true;}
        };
        var motion=new AuthoritativeMovement(new MovementCollisionWorld(shape),at,new Angles(0,0));
        motion.profile(new Profile(Mode.SURVIVAL,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER));motion.markLoaded();
        motion.updatePhysics(new Physics(at,ZERO,true,false,false,false,null,false));return motion;
    }
    private static void player(LiveItemEntities owner,AuthoritativeMovement motion,double x,double z){
        var at=new Vec3(x,64,z);
        motion.updatePhysics(new Physics(at,ZERO,true,false,false,false,null,false));
        owner.followSnowballs(PLAYER,100,motion.snapshot());
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,boolean selected)throws Exception{
        return owner(level,disk,ids,seeds,sounds,posts,selected,false);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,boolean selected,boolean uncertain)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(posts::add);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var reservations=new StockConstructorReservations(seeds,0);if(uncertain)reservations.uncertain();
            o.bindNativeSavedConstructorReservations(reservations);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }


    private static double d(String s){return Double.longBitsToDouble(Long.parseUnsignedLong(s));}
    private static int i(String s){return Integer.parseInt(s);}
    private static String cell(BlockPos p){return p==null?"-":p.x()+","+p.y()+","+p.z();}
    private static String remaining(StockGroundFollow.View view){
        return view.remaining().isEmpty()?"-":String.join(";",view.remaining().stream().map(StockGroundZombieStrikeOwnerTest::cell).toList());
    }
    record Observed(List<Byte> flags,List<PlayHeldInputPackets.SwingAnimation> swings){}
    private static Observed watch(LiveResidentMobTracker tracker,LiveItemEntities owner,int id)throws Exception{
        int meta=new PacketReader(PlayEntityMetadata.write(new PlayEntityMetadata.Update(id,List.of()))).varInt();
        int swing=new PacketReader(PlayHeldInputPackets.writeSwing(new PlayHeldInputPackets.SwingAnimation(id,0,1,6))).varInt();
        var result=new ArrayList<Byte>();var animation=new ArrayList<PlayHeldInputPackets.SwingAnimation>();
        for(var p:tracker.refresh(owner.mobViews(),List.of(),START,c->true)){
            int kind=new PacketReader(p).varInt();
            if(kind==meta){
                var update=PlayEntityMetadata.read(p);
                eq(update.entity(),id,"actual watched entity");
                for(var f:update.fields())if(f.slot()==15)result.add(((PlayEntityMetadata.Tiny)f.value()).value());
            }else if(kind==swing)animation.add(PlayHeldInputPackets.readSwing(p));
        }
        return new Observed(result,animation);
    }
    private static String bits(Vec3 v){return Long.toUnsignedString(Double.doubleToRawLongBits(v.x()))+","+
            Long.toUnsignedString(Double.doubleToRawLongBits(v.y()))+","+Long.toUnsignedString(Double.doubleToRawLongBits(v.z()));}
    private static int run(Path root,List<String[]> rows,boolean selected)throws Exception{
        var first=rows.getFirst();int mode=i(first[0]),id=i(first[1]);long base=Long.parseLong(first[2]);
        var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);}
            level.settleBetweenTicks();
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(initial()),0,()->{});
            var ids=new AtomicInteger(id-1);var seeds=new RegionCounters.Seeds(base,0);var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
            var o=owner(level,disk,ids,seeds,sounds,posts,selected);
            var demand=Set.copyOf(level.fullDemand());int frames=0,attacks=0;
            String supplied=Objects.requireNonNull(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"),"pinned registry required");
            var registry=PinnedVanillaRegistrySnapshot.load(Path.of(supplied));
            var tracker=new LiveResidentMobTracker(registry);
            var motion=victim(new Vec3(d(first[4]),64,d(first[5])));
            var damage=new LiveMobDamage();damage.bindPlayer(PLAYER);
            var vitals=new StockPlayVitals(null);var inventory=new StockPlayInventoryOwner(null,0,()->true);
            inventory.ingress().attach();
            eq(damage.tick(o,motion,vitals,inventory,registry,100,2,true,p->{}).isEmpty(),true,"initial real player damage owner");
            boolean aggressive=false;watch(tracker,o,id);
            var previous=disk.read(COL).entities();
            for(var s:rows){
                String why=mode+"/"+id+"/"+base+"/"+selected+"/"+s[3];int tick=i(s[3]);sounds.clear();posts.clear();
                vitals.tick(2,false);player(o,motion,d(s[4]),d(s[5]));
                eq(Boolean.parseBoolean(s[s.length-1]),false,why+" no native push overlap");
                o.tick(List.of(COL),Map.of(COL,1L),99L+tick,2);o.flush(99+tick,()->{});
                var v=o.nativeGroundZombie(ID);
                if(v==null)throw new AssertionError(why+" missing actual ground zombie owner");
                eq(o.mobGoalTarget(ID),PLAYER,why+" target");
                int struck=i(s[7]);eq(o.mobAttacks().size(),attacks+struck,why+" native strikes");
                if(struck!=0){
                    var attack=o.mobAttacks().getLast();
                    eq(attack.target(),PLAYER,why+" actual attack peer");eq(attack.attacker(),id,why+" actual cause");
                    eq(attack.residentAttacker(),ID,why+" actual resident UUID");eq(attack.damage(),3F,why+" ordinary damage offer");
                    eq(bits(attack.position()),s[s.length-2],why+" exact pre-move strike source");
                }
                attacks+=struck;
                var packets=damage.tick(o,motion,vitals,inventory,registry,100,2,true,p->{});
                eq(vitals.health(),20F-attacks*3F,why+" accepted physical ordinary victim health");
                eq(packets.isEmpty(),struck==0,why+" existing hurt-owner publication");
                if(struck!=0){
                    int type=registry.networkId("minecraft:damage_type","minecraft:mob_attack").orElseThrow();
                    var expected=new PlayCombatPackets.Damage(100,type,OptionalInt.of(id),OptionalInt.of(id),Optional.empty()).encode();
                    eq(packets.stream().filter(b->Arrays.equals(b,expected)).count(),1L,why+" actual source/receiver damage packet");
                    eq(packets.stream().filter(b->Arrays.equals(b,vitals.healthPacket())).count(),1L,why+" actual current player health packet");
                }
                eq(damage.tick(o,motion,vitals,inventory,registry,100,2,true,p->{}).isEmpty(),true,why+" no second payment of one attack receipt");
                eq(v.lastCheck(),Long.parseLong(s[9]),why+" native last canUse");
                eq(v.untilAttack(),i(s[10]),why+" native attack cooldown");
                eq(v.recalc(),i(s[11]),why+" native retry count");eq(v.arms(),i(s[12]),why+" native arm clock");
                eq(v.aggressive(),Boolean.parseBoolean(s[13]),why+" native aggressive");
                eq(v.unseen(),i(s[s.length-5]),why+" native unseen clock");
                var watched=watch(tracker,o,id);eq(watched.flags(),v.aggressive()==aggressive?List.of():List.of((byte)(v.aggressive()?4:0)),why+" exact watched slot15 transition");
                int swings=i(s[s.length-4]);eq(watched.swings().size(),swings,why+" actual native swing events");
                if(swings!=0){var f=s[s.length-3].split(",");
                    eq(watched.swings().getFirst(),new PlayHeldInputPackets.SwingAnimation(id,i(f[0]),i(f[1]),i(f[2])),why+" native hand/kind/duration");
                }
                aggressive=v.aggressive();
                eq((o.mobViews().getFirst().flags()&4)!=0,aggressive,why+" live mob aggressive flag");
                var n=v.navigation();eq(n.next(),i(s[14]),why+" native cursor");eq(n.made(),Long.parseLong(s[15]),why+" native path count");
                eq(n.id()==null?"-":n.id().toString(),s[16],why+" native path id");eq(cell(n.target()),s[17],why+" native path target");
                eq(remaining(n),s[18],why+" native path nodes");eq(n.countdown(),i(s[19]),why+" native watchdog");
                eq(Float.floatToRawIntBits(n.waypoint()),Integer.parseUnsignedInt(s[20]),why+" native tolerance");
                eq(Float.floatToRawIntBits(n.speed()),Integer.parseUnsignedInt(s[21]),why+" native speed");
                var live=o.mobViews().getFirst();var p=live.position();var vel=live.velocity();
                double[] raw={p.x(),p.y(),p.z(),vel.x(),vel.y(),vel.z()};
                for(int i=0;i<6;i++)eq(Double.doubleToRawLongBits(raw[i]),Long.parseUnsignedLong(s[22+i]),why+" native body bits "+i);
                eq(o.bodyRandomState(ID).orElseThrow().seed(),Long.parseUnsignedLong(s[28]),why+" actual body RNG");
                eq(Float.floatToRawIntBits(live.yaw()),Integer.parseUnsignedInt(s[29]),why+" yaw");
                eq(Float.floatToRawIntBits(live.pitch()),Integer.parseUnsignedInt(s[30]),why+" pitch");
                eq(Float.floatToRawIntBits(live.headYaw()),Integer.parseUnsignedInt(s[31]),why+" head yaw");
                eq(sounds.size(),i(s[32]),why+" native sounds");
                eq(posts.size(),sounds.stream().filter(a->a.kind().name().equals("minecraft:entity.zombie.step")).mapToInt(a->1).sum(),why+" actual terrain STEP callbacks");
                for(int i=0;i<sounds.size();i++){
                    var q=sounds.get(i);eq(q.kind().name(),"minecraft:"+s[33+3*i],why+" sound");
                    eq(Float.floatToRawIntBits(q.kind().volume()),Integer.parseUnsignedInt(s[34+3*i]),why+" volume");
                    eq(Float.floatToRawIntBits(q.pitch()),Integer.parseUnsignedInt(s[35+3*i]),why+" pitch sound");
                }
                previous=new ItemEntityAnvil(root.resolve("entities")).read(COL).entities();
                var save=previous.getFirst().children();eq(save.get("Pos"),vec(p),why+" physical position");
                eq(save.get("Motion"),vec(vel),why+" physical motion");eq(save.get("Health"),new FloatTag(20),why+" no fake damage");
                eq(Set.copyOf(level.fullDemand()),demand,why+" no new demand");frames++;
            }
            // This peer is permitted and actually inside the body now.
            // The new exact lane must retire instead of pretending native
            // push/cramming or delivering another swing during cooldown.
            eq(o.nativeGroundZombie(ID).untilAttack()>1,true,"active cooldown before overlap control");
            var at=o.mobViews().getFirst().position();
            player(o,motion,at.x()+.15,at.z());
            o.tick(List.of(COL),Map.of(COL,1L),100L+frames,2);o.flush(100+frames,()->{});
            eq(o.nativeGroundZombie(ID),null,"actual overlapping player retires isolated owner");
            eq(watch(tracker,o,id).swings().isEmpty(),true,"no new exact swing on overlap");
            eq(o.mobAttacks().size(),attacks,"remaining strike clock forbids duplicate");
            eq(damage.tick(o,motion,vitals,inventory,registry,100,2,true,p->{}).isEmpty(),true,"no duplicate actual damage");
            previous=new ItemEntityAnvil(root.resolve("entities")).read(COL).entities();
            eq(Set.copyOf(level.fullDemand()),demand,"unchanged ticket demand at withdrawal");
            var prior=new CompoundTag(Map.of("DataVersion",new IntTag(PlayerSaveFiles.VERSION),"UUID",LiveItemEntities.uuidTag(PLAYER),
                    "Dimension",new StringTag("minecraft:overworld"),"Pos",vec(motion.snapshot().position()),
                    "Motion",vec(motion.snapshot().physics().velocity()),"Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0)))));
            var savedPlayer=StockPlayerSlots.write(StockPlayVitals.merge(prior,vitals.snapshot()),inventory.inventory(),0);
            var files=root.resolve("players/data");new PlayerSaveFiles(files,java.time.Clock.systemUTC()).save(PLAYER,savedPlayer);
            var coldPlayer=new PlayerSaveFiles(files,java.time.Clock.systemUTC()).load(PLAYER).orElseThrow().data();
            eq(new StockPlayVitals(coldPlayer).health(),vitals.health(),"actual struck player cold health");
            eq(coldPlayer.children().get("Motion"),prior.children().get("Motion"),"actual struck player cold motion");
            o.unload(COL);o=owner(level,new ItemEntityAnvil(root.resolve("entities")),ids,seeds,sounds,posts,selected);
            eq(new ItemEntityAnvil(root.resolve("entities")).read(COL).entities(),previous,"cold physical zombie body");
            var cold=o.nativeGroundZombie(ID);
            if(cold!=null){eq(cold.navigation().made(),0L,"cold navigation is newly constructed");eq(cold.arms(),0,"no saved aggressive clock");}
            return frames;
        }
    }
    public static void main(String[] args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        var rows=args.length==1?Files.readAllLines(Path.of(args[0])):new String(Objects.requireNonNull(StockGroundZombieStrikeOwnerTest.class.getResourceAsStream("stock-ground-zombie-strike-source.tsv")).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        for(var row:rows){var s=row.split(" ");cases.computeIfAbsent(s[0]+"/"+s[1]+"/"+s[2],ignored->new ArrayList<>()).add(s);}
        var root=Files.createTempDirectory("stock-zombie-ground-chase");int frames=0;
        try{for(var entry:cases.entrySet())for(boolean selected:new boolean[]{false,true})frames+=run(root.resolve(entry.getKey().replace('/','-')+"-"+selected),entry.getValue(),selected);}
        finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(args.length==0){
            eq(cases.size(),8,"complete native strike routes");eq(frames,356,"complete actual physical chase frames");
            eq(rows.stream().mapToInt(row->i(row.split(" ")[7])).sum()*2,24,"complete actual native strike offers");
        }
        System.out.println("native ground zombie strikes: "+frames+" physical native frames");
    }
}
