package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.game.MovementShapeCatalog;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayEntityMetadata;
import calcite.wire.PacketReader;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class StockGroundZombieSelectionOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,1);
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
    private static void player(LiveItemEntities owner,int id,double x,double z){
        var at=new Vec3(x,64,z);
        var state=new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(3171,id),id,state);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
                                        RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,boolean selected,boolean griefing)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,griefing,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(posts::add);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var reservations=new StockConstructorReservations(seeds,0);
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
        return view.remaining().isEmpty()?"-":String.join(";",view.remaining().stream().map(StockGroundZombieSelectionOwnerTest::cell).toList());
    }
    private static List<Byte> flags(LiveResidentMobTracker tracker,LiveItemEntities owner,int id)throws Exception{
        if(tracker==null)return List.of();
        int meta=new PacketReader(PlayEntityMetadata.write(new PlayEntityMetadata.Update(id,List.of()))).varInt();
        var result=new ArrayList<Byte>();
        for(var p:tracker.refresh(owner.mobViews(),List.of(),START,c->true))
            if(new PacketReader(p).varInt()==meta){
                var update=PlayEntityMetadata.read(p);
                eq(update.entity(),id,"actual watched entity");
                for(var f:update.fields())if(f.slot()==15)result.add(((PlayEntityMetadata.Tiny)f.value()).value());
            }
        return result;
    }
    private static int run(Path root,List<String[]> rows,boolean selected)throws Exception{
        var first=rows.getFirst();int mode=i(first[0]),id=i(first[1]);long base=Long.parseLong(first[2]);
        var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        if(mode%3==2){
            store.load(COL);var doc=store.read(COL).orElseThrow();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates().size(),0);
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            for(int z=6;z<=8;z++)for(int y=64;y<=66;y++)palette.set(12,y&15,z,stone);
            store.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),VanillaWorldRegistries.v26_4_1().blockStates(),palette)));
        }
        if(mode>=4){
            var eggCol=new ChunkPos(-1,-1);store.load(eggCol);var doc=store.read(eggCol).orElseThrow();
            var registry=VanillaWorldRegistries.v26_4_1();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.blockStates().size(),0);
            palette.set(3,0,3,registry.blockStates().decode(new StringTag("minecraft:turtle_egg")));
            if(mode!=6)palette.set(3,1,3,registry.blockStates().decode(new StringTag("minecraft:stone")));
            store.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),registry.blockStates(),palette)));
        }
        try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);}
            level.settleBetweenTicks();
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(initial()),0,()->{});
            var ids=new AtomicInteger(id-1);var seeds=new RegionCounters.Seeds(base,0);var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
            var o=owner(level,disk,ids,seeds,sounds,posts,selected,mode>=3);
            var demand=Set.copyOf(level.fullDemand());int frames=0,attacks=0;
            String supplied=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
            var tracker=supplied==null?null:new LiveResidentMobTracker(PinnedVanillaRegistrySnapshot.load(Path.of(supplied)));
            boolean aggressive=false;flags(tracker,o,id);
            var previous=disk.read(COL).entities();
            for(var s:rows){
                String why=mode+"/"+id+"/"+base+"/"+selected+"/"+s[3];int tick=i(s[3]);sounds.clear();posts.clear();
                // Deliberately reverse actual enrollment order relative to
                // the native fixture. No source tie-order guess is needed.
                player(o,102,d(s[s.length-4]),d(s[s.length-3]));
                player(o,101,d(s[s.length-6]),d(s[s.length-5]));
                player(o,100,d(s[4]),d(s[5]));
                eq(Boolean.parseBoolean(s[s.length-7]),false,why+" disjoint native bodies");
                o.tick(List.of(COL),Map.of(COL,1L),99L+tick,2);o.flush(99+tick,()->{});
                var v=o.nativeGroundZombie(ID);
                if(v==null)throw new AssertionError(why+" missing actual ground zombie owner");
                eq(o.mobGoalTarget(ID),new UUID(3171,i(s[6])),why+" exact native selected target");
                eq(v.removeBlockDelay(),i(s[s.length-2]),why+" source RemoveBlock nextStartTick");
                eq(Boolean.parseBoolean(s[s.length-1]),false,why+" native RemoveBlock not running");
                eq(o.mobAttacks().size(),attacks+i(s[7]),why+" native strikes");attacks+=i(s[7]);
                eq(v.lastCheck(),Long.parseLong(s[9]),why+" native last canUse");
                eq(v.untilAttack(),i(s[10]),why+" native attack cooldown");
                eq(v.recalc(),i(s[11]),why+" native retry count");eq(v.arms(),i(s[12]),why+" native arm clock");
                eq(v.aggressive(),Boolean.parseBoolean(s[13]),why+" native aggressive");
                eq(v.unseen(),i(s[s.length-11]),why+" native unseen clock");
                if(tracker!=null){
                    eq(flags(tracker,o,id),v.aggressive()==aggressive?List.of():List.of((byte)(v.aggressive()?4:0)),why+" exact watched slot15 transition");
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
            // A nearer join has not replaced the selected native target.
            // Actual equal-score initial candidates belong to native
            // players_in_order and are not admitted by this component.
            if(mode==0){
                // A nonselected, current pushable player overlaps the body.
                // It must retire the exact lane rather than skip that peer.
                var at=o.mobViews().getFirst().position();
                player(o,100,15.5,15.5);player(o,101,2.5,2.5);player(o,102,at.x(),at.z());
                o.tick(List.of(COL),Map.of(COL,1L),100L+frames,2);
                eq(o.nativeGroundZombie(ID),null,"unowned peer overlap retires native route");
                eq(o.mobAttacks().size(),attacks,"no new strike on unrelated peer overlap");
                o.flush(100+frames,()->{});
                previous=new ItemEntityAnvil(root.resolve("entities")).read(COL).entities();
            }
            eq(Set.copyOf(level.fullDemand()),demand,"unchanged ticket demand at withdrawal");
            o.unload(COL);o=owner(level,new ItemEntityAnvil(root.resolve("entities")),ids,seeds,sounds,posts,selected,mode>=3);
            eq(new ItemEntityAnvil(root.resolve("entities")).read(COL).entities(),previous,"cold physical zombie body");
            var cold=o.nativeGroundZombie(ID);
            if(cold!=null){eq(cold.navigation().made(),0L,"cold navigation is newly constructed");eq(cold.arms(),0,"no saved aggressive clock");}
            return frames;
        }
    }
    private static void refusal(Path root,int mode,String[] nativePositive)throws Exception{
        var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        // mode 0 equal-score players, 1 actual positive egg, 2 unknown FULL
        // candidate range. No extra ticket may be acquired by a refusal.
        if(mode==1){
            var col=new ChunkPos(-1,-1);store.load(col);var doc=store.read(col).orElseThrow();
            var reg=VanillaWorldRegistries.v26_4_1();var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,reg.blockStates().size(),0);
            palette.set(3,0,3,reg.blockStates().decode(new StringTag("minecraft:turtle_egg")));
            store.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),reg.blockStates(),palette)));
        }
        try(var level=mode==2?new TicketedStockLevel(1,1,store,p->{throw new AssertionError("unrequested generation");},new StockAnimalStepOwnerTest.Immediate(),true,StockAnimalStepOwnerTest.TICKS,()->0L,StockAnimalStepOwnerTest.BOUNDS):TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);}
            level.settleBetweenTicks();
            var disk=new ItemEntityAnvil(root.resolve("entities"));CompoundTag row=initial();
            // Radius reaches beyond the existing 3x3 actual held area.
            if(mode==2){var fields=new LinkedHashMap<>(row.children());fields.put("Pos",vec(new Vec3(1.5,64,8.5)));row=new CompoundTag(fields);}
            disk.initializeIfAbsent(COL,List.of(row),0,()->{});
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
            var o=owner(level,disk,new AtomicInteger(0),new RegionCounters.Seeds(13L,0),sounds,posts,false,mode!=0);
            var demand=Set.copyOf(level.fullDemand());
            if(mode==0){player(o,100,14.5,8.5);player(o,101,2.5,8.5);}
            else if(mode==1){
                // Actual source found a removable egg (sets delay=10),
                // even though the higher priority melee superseded it.
                eq(i(nativePositive[nativePositive.length-2]),10,"native positive search witness");
                eq(nativePositive[1]+"/"+nativePositive[2],"1/13","same native constructor");
                player(o,100,d(nativePositive[4]),d(nativePositive[5]));
                player(o,101,d(nativePositive[nativePositive.length-6]),d(nativePositive[nativePositive.length-5]));
                player(o,102,d(nativePositive[nativePositive.length-4]),d(nativePositive[nativePositive.length-3]));
            }
            else{player(o,100,7.5,8.5);player(o,101,7.5,3.5);
                eq(level.fullResidencyOrder(new ChunkPos(-2,0)),0L,"actual unavailable native search holder");}
            o.tick(List.of(COL),Map.of(COL,1L),100,2);
            eq(o.nativeGroundZombie(ID),null,"actual held refusal "+mode);
            eq(Set.copyOf(level.fullDemand()),demand,"no new tickets on refused goal "+mode);
            eq(o.mobAttacks().isEmpty(),true,"no contact attack on refused goal "+mode);
        }
    }
    public static void main(String[] args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        var rows=args.length==1?Files.readAllLines(Path.of(args[0])):new String(Objects.requireNonNull(StockGroundZombieSelectionOwnerTest.class.getResourceAsStream("stock-ground-zombie-selection-source.tsv")).readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
        var positive=new ArrayList<String[]>();
        for(var row:rows){var s=row.split(" ");if(i(s[0])==6){positive.add(s);continue;}
            cases.computeIfAbsent(s[0]+"/"+s[1]+"/"+s[2],ignored->new ArrayList<>()).add(s);}
        if(args.length==0){
            eq(cases.size(),24,"all exact source routes");eq(positive.size(),4,"positive native RemoveBlock trials");
            for(var s:positive)eq(i(s[s.length-2]),10,"actual source found egg");
        }
        var root=Files.createTempDirectory("stock-zombie-ground-selection");int frames=0;
        try{for(var entry:cases.entrySet())for(boolean selected:new boolean[]{false,true})frames+=run(root.resolve(entry.getKey().replace('/','-')+"-"+selected),entry.getValue(),selected);
            for(int mode=0;mode<3;mode++)refusal(root.resolve("refusal-"+mode),mode,positive.getFirst());}
        finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(args.length==0)eq(frames,1344,"all physical native frames");
        System.out.println("native ground zombie target selection: "+frames+" physical native frames");
    }
}
