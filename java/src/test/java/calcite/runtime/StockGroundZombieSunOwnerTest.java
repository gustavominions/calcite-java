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

public final class StockGroundZombieSunOwnerTest {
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
    private static void player(LiveItemEntities owner,double x,double z){
        var at=new Vec3(x,64,z);
        var state=new Snapshot(new Physics(at,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,at,at,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PLAYER,100,state);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,
            RegionCounters.Seeds seeds,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
            boolean selected,java.util.concurrent.atomic.AtomicBoolean burns,int darkening,StockSpawnSettings climate,boolean wetSource)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("unexpected terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("unexpected terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("unexpected terrain change");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(posts::add);
        // The actual accepted ordinary source has known no precipitation.
        physics.nativeSlimeRainFacts(()->wetSource,climate,63);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected)o.bindNativeSavedConstructorReservations(new StockConstructorReservations(seeds,0));
        else o.bindBodySeeds(seeds,()->0L);
        o.spawnSettings(climate);o.spawnRules(()->false,()->false);o.spawnLight("minecraft:overworld",()->false);o.bindResidentIdleAmbient(sounds::add);o.sunBurning(burns::get);o.skyDarkening(()->darkening);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var p=new ChunkPos(x,z);if(level.full(p).isPresent())o.activate(p);
        }
        return o;
    }
    private static double d(String s){return Double.longBitsToDouble(Long.parseUnsignedLong(s));}
    private static int i(String s){return Integer.parseInt(s);}
    private static String cell(BlockPos p){return p==null?"-":p.x()+","+p.y()+","+p.z();}
    private static String remaining(StockGroundFollow.View view){
        return view.remaining().isEmpty()?"-":String.join(";",view.remaining().stream().map(StockGroundZombieSunOwnerTest::cell).toList());
    }
    private static List<Byte> flags(LiveResidentMobTracker tracker,LiveItemEntities owner,int id,int slot)throws Exception{
        if(tracker==null)return List.of();
        int meta=new PacketReader(PlayEntityMetadata.write(new PlayEntityMetadata.Update(id,List.of()))).varInt();
        var result=new ArrayList<Byte>();
        for(var p:tracker.refresh(owner.mobViews(),List.of(),START,c->true))
            if(new PacketReader(p).varInt()==meta){
                var update=PlayEntityMetadata.read(p);
                eq(update.entity(),id,"actual watched entity");
                for(var f:update.fields())if(f.slot()==slot)result.add(((PlayEntityMetadata.Tiny)f.value()).value());
            }
        return result;
    }
    record Sun(int scene,long before,int block,int sky,int dark,boolean enabled,int brightness,boolean draw,boolean sees,long after,int fire,int shown){
        static Sun row(String line){String[] a=line.split("\t");return new Sun(i(a[0]),Long.parseLong(a[1]),i(a[2]),i(a[3]),i(a[4]),Boolean.parseBoolean(a[5]),
                Integer.parseUnsignedInt(a[6]),Boolean.parseBoolean(a[7]),Boolean.parseBoolean(a[8]),Long.parseLong(a[9]),i(a[10]),i(a[11]));}
    }
    private static void compareBody(String[] s,LiveItemEntities o,LiveResidentMobs.View live,List<ResidentIdleAmbient.Sound> sounds,
                                    List<LiveItemPhysics.GroundLanding> posts,String why){
        var v=o.nativeGroundZombie(ID);if(v==null)throw new AssertionError(why+" missing actual ground zombie owner");
        eq(o.mobGoalTarget(ID),PLAYER,why+" target");
        eq(v.lastCheck(),Long.parseLong(s[9]),why+" native last canUse");eq(v.untilAttack(),i(s[10]),why+" native attack cooldown");
        eq(v.recalc(),i(s[11]),why+" native retry");eq(v.arms(),i(s[12]),why+" native arms");
        eq(v.aggressive(),Boolean.parseBoolean(s[13]),why+" native aggression");eq(v.unseen(),i(s[s.length-1]),why+" native unseen");
        var n=v.navigation();eq(n.next(),i(s[14]),why+" native cursor");eq(n.made(),Long.parseLong(s[15]),why+" native path count");
        eq(n.id()==null?"-":n.id().toString(),s[16],why+" native path id");eq(cell(n.target()),s[17],why+" native path target");
        eq(remaining(n),s[18],why+" native nodes");eq(n.countdown(),i(s[19]),why+" native watchdog");
        eq(Float.floatToRawIntBits(n.waypoint()),Integer.parseUnsignedInt(s[20]),why+" native tolerance");
        eq(Float.floatToRawIntBits(n.speed()),Integer.parseUnsignedInt(s[21]),why+" native speed");
        var p=live.position();var vel=live.velocity();double[] raw={p.x(),p.y(),p.z(),vel.x(),vel.y(),vel.z()};
        for(int i=0;i<6;i++)eq(Double.doubleToRawLongBits(raw[i]),Long.parseUnsignedLong(s[22+i]),why+" native body bits "+i);
        eq(Float.floatToRawIntBits(live.yaw()),Integer.parseUnsignedInt(s[29]),why+" yaw");
        eq(Float.floatToRawIntBits(live.pitch()),Integer.parseUnsignedInt(s[30]),why+" pitch");
        eq(Float.floatToRawIntBits(live.headYaw()),Integer.parseUnsignedInt(s[31]),why+" head yaw");
        eq(sounds.size(),i(s[32]),why+" native sounds");
        eq(posts.size(),sounds.stream().filter(a->a.kind().name().equals("minecraft:entity.zombie.step")).mapToInt(a->1).sum(),why+" actual STEP");
        for(int i=0;i<sounds.size();i++){
            var q=sounds.get(i);eq(q.kind().name(),"minecraft:"+s[33+3*i],why+" sound");
            eq(Float.floatToRawIntBits(q.kind().volume()),Integer.parseUnsignedInt(s[34+3*i]),why+" volume");
            eq(Float.floatToRawIntBits(q.pitch()),Integer.parseUnsignedInt(s[35+3*i]),why+" pitch sound");
        }
    }
    private static int run(Path root,List<String[]> rows,boolean selected,int mode,List<Sun> suns,StockSpawnSettings climate)throws Exception{
        var first=rows.getFirst();int id=i(first[1]);long base=Long.parseLong(first[2]);
        // mode0 native dark no draw, mode1 bright miss first turn,
        // mode2 actual block-light sheltered roll on turn15,
        // mode3 same native pre-sun cursor fully open sky ignition.
        int sky=mode==2?0:15,block=mode==2?15:0,darkening=mode==0?15:0;
        var burns=new java.util.concurrent.atomic.AtomicBoolean(mode==0||mode==4);
        var storage=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
            var col=new ChunkPos(x,z);storage.load(col);var doc=storage.read(col).orElseThrow();
            var palette=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,VanillaWorldRegistries.v26_4_1().blockStates().size(),0);
            storage.write(doc.withSection(ChunkSectionNbt.create(4).withPalette(palette.kind(),VanillaWorldRegistries.v26_4_1().blockStates(),palette)
                    .withLight(true,new NibbleLayer(sky)).withLight(false,new NibbleLayer(block))));
        }
        try(var level=TicketedStockReadinessTest.level(storage);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var p=new ChunkPos(x,z);level.startWork(p,true);level.startWork(p,false);
            }
            level.settleBetweenTicks();
            var disk=new ItemEntityAnvil(root.resolve("entities"));disk.initializeIfAbsent(COL,List.of(initial()),0,()->{});
            var ids=new AtomicInteger(id-1);var seeds=new RegionCounters.Seeds(base,0);
            var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
            var o=owner(level,disk,ids,seeds,sounds,posts,selected,burns,darkening,climate,mode==4);
            var demand=Set.copyOf(level.fullDemand());
            if(mode==4){
                // A real configured raining source cannot be admitted by
                // the dry daylight continuation even where a local rain
                // callback would happen to report no drops.
                if(o.nativeGroundZombie(ID)==null)throw new AssertionError("missing existing ground source before rain guard");
                player(o,d(first[4]),d(first[5]));o.tick(List.of(COL),Map.of(COL,1L),100L,2);
                eq(o.nativeGroundZombie(ID),null,"known raining source keeps existing refusal");
                eq(Set.copyOf(level.fullDemand()),demand,"no rain-source authority change");
                o.flush(100,()->{});o.unload(COL);return 0;
            }
            var tracker=new LiveResidentMobTracker(PinnedVanillaRegistrySnapshot.load(Path.of(System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT"))));
            flags(tracker,o,id,0);
            var expectedCut=suns.get(mode==0?3:mode==1?0:mode==2?2:1);
            int turnCut=mode==1?1:mode==0?28:15,frames=0;
            for(var s:rows){
                int tick=i(s[3]);if(tick>turnCut)break;
                if(mode!=0)burns.set(tick==turnCut);
                String why=id+"/"+selected+"/"+mode+"/"+tick;sounds.clear();posts.clear();
                player(o,d(s[4]),d(s[5]));
                o.tick(List.of(COL),Map.of(COL,1L),99L+tick,2);o.flush(99+tick,()->{});
                var live=o.mobViews().getFirst();
                compareBody(s,o,live,sounds,posts,why);
                var eye=new BlockPos((int)Math.floor(live.position().x()),65,(int)Math.floor(live.position().z()));
                eq(level.light(eye,true),sky,why+" physical held eye sky");eq(level.light(eye,false),block,why+" physical held eye block");
                long pre=Long.parseUnsignedLong(s[28]);
                if(mode!=0&&tick==turnCut)eq(pre,expectedCut.before(),why+" full native pre-sun cursor");
                eq(o.bodyRandomState(ID).orElseThrow().seed(),mode!=0&&tick==turnCut?expectedCut.after():pre,why+" post-sun native cursor");
                var saved=disk.read(COL).entities().getFirst().children();
                eq(saved.get("Pos"),vec(live.position()),why+" cold physical position");
                eq(saved.get("Motion"),vec(live.velocity()),why+" cold physical motion");
                eq(saved.get("Fire"),new ShortTag((short)(mode!=0&&tick==turnCut?expectedCut.fire():0)),why+" physical retained fire");
                eq(live.sharedFlags()&1,0,why+" native base ON_FIRE not changed by late ignite");
                eq(flags(tracker,o,id,0).stream().anyMatch(f->(f&1)!=0),false,why+" actual tracked slot0 no late fire");
                eq(saved.get("Health"),new FloatTag(20),why+" no damage expansion");
                eq(o.mobAttacks().size(),0,why+" unchanged non-striking source");
                eq(Set.copyOf(level.fullDemand()),demand,why+" no new demand");
                frames++;
            }
            // For the altered-cursor shaded/miss cases the already-owned
            // actual pursuit must survive following daylight turns. These
            // are continuity checks, not a reconstructed full native route.
            if(mode==1||mode==2){
                for(int k=0;k<3;k++){
                    var s=rows.get(turnCut+k);player(o,d(s[4]),d(s[5]));
                    // Miss case stops new sun trials at the next turn; the
                    // sheltered owner continues real post-travel trials.
                    burns.set(mode==2);o.tick(List.of(COL),Map.of(COL,1L),100L+turnCut+k,2);
                    o.flush(100+turnCut+k,()->{});
                    if(o.nativeGroundZombie(ID)==null)throw new AssertionError("daylight source discarded retained pursuit "+mode+"/"+k);
                    eq(disk.read(COL).entities().getFirst().children().get("Fire"),new ShortTag((short)0),"sheltered continuity");
                    eq(Set.copyOf(level.fullDemand()),demand,"unchanged demand through retained chase");
                }
            }else if(mode==3&&!selected){
                // No new on_fire damage owner. At the subsequent real base
                // damage cut the preexisting fallback retires this exact
                // pursuit; the same already-ignited body is visibly burning.
                var next=rows.get(turnCut);player(o,d(next[4]),d(next[5]));burns.set(false);
                o.tick(List.of(COL),Map.of(COL,1L),100L+turnCut,2);o.flush(100+turnCut,()->{});
                eq(o.nativeGroundZombie(ID),null,"existing following damage/body fallback");
                eq(o.mobViews().getFirst().sharedFlags()&1,1,"shared fire on next base tick");
                eq(flags(tracker,o,id,0).stream().anyMatch(f->(f&1)!=0),true,"actual watched slot0 on next base tick");
                eq(disk.read(COL).entities().getFirst().children().get("Fire"),new ShortTag((short)159),"existing base fire decrement");
            }
            o.unload(COL);eq(Set.copyOf(level.fullDemand()),demand,"no new holder demand at handoff");
            return frames;
        }
    }
    public static void main(String[] args)throws Exception{
        var cases=new LinkedHashMap<Integer,List<String[]>>();
        try(var in=Objects.requireNonNull(StockGroundZombieSunOwnerTest.class.getResourceAsStream("stock-ground-zombie-chase-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var t=line.split(" ");if(i(t[0])==0)cases.computeIfAbsent(i(t[1]),ignored->new ArrayList<>()).add(t);
            }
        }
        List<Sun> suns;
        try(var in=Objects.requireNonNull(StockGroundZombieSunOwnerTest.class.getResourceAsStream("stock-ground-zombie-sun-source.tsv"))){
            suns=new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().map(Sun::row).toList();
        }
        // Independent native arithmetic/cursor projection at old native
        // pre-sun cursors, including f32 near-half brightness and lazy sky.
        for(var s:suns){
            float light=LiveResidentMobs.magicBrightness(Math.max(s.block(),s.sky()-s.dark()),0);
            eq(Float.floatToRawIntBits(light),s.brightness(),"native magic light");
            var state=StockGroundZombieChase.State.initial(WorldgenRandom.Legacy.fromRaw(s.before()).snapshot());
            var seen=new AtomicInteger();
            var sun=s.enabled()?StockGroundZombieChase.sun(state,light,()->{seen.incrementAndGet();return s.sky()>=15;}):
                    new StockGroundZombieChase.SunTurn(state,false);
            eq(sun.next().random().seed(),s.after(),"native scoped post-sun cursor");eq(sun.ignites(),s.fire()>0,"native scoped ignite");
            eq(seen.get(),s.sees()?1:0,"native late sky read");
        }
        var jar=Path.of(System.getenv("CALCITE_TEST_SERVER_JAR"));var climate=StockSpawnSettings.load(jar);
        var root=Files.createTempDirectory("stock-zombie-ground-sun");int frames=0;
        try{
            for(var e:cases.entrySet())for(boolean selected:new boolean[]{false,true})for(int mode=0;mode<4;mode++)
                frames+=run(root.resolve(e.getKey()+"-"+selected+"-"+mode),e.getValue(),selected,mode,suns,climate);
            run(root.resolve("rain-refusal"),cases.get(1),false,4,suns,climate);
        }finally{StockInsideReadOrderTest.cleanup(root);}
        eq(frames,236,"full native prior chase plus terminal illumination cuts");
        System.out.println(frames+" physical native-reference chase frames, 4 bright misses, 4 sheltered positive trials, 4 positive sun ignitions, 24 continuing source checks, 2 existing next-base handoffs, one actual raining-source refusal");
    }
}
