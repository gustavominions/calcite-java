package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual native ordinary no-target grounded Blaze goal/path and physical body. */
public final class StockBlazeGroundGoalOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,1);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag initial(int mode,boolean silent){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:blaze"));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(START));
        f.put("Motion",vec(mode==1?new Vec3(.035,-.0784000015258789,-.017):new Vec3(0,-.0784000015258789,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(mode==1?23:0),new FloatTag(mode==1?-7:0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(20));
        f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(silent)f.put("Silent",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        boolean uncertain)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,false,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));if(posts!=null)physics.nativeGroundPosts(posts::add);
        var o=new LiveItemEntities(physics,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var r=new StockConstructorReservations(seeds,0);if(uncertain)r.uncertain();o.bindNativeSavedConstructorReservations(r);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}
    private static final class Stats{int starts,stops,active,motions,looks,steps,sounds,cold,withdrawals,heldPaths;}
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,Stats stats)throws Exception{
        var first=rows.getFirst();int mode=Integer.parseInt(first[0]),startId=Integer.parseInt(first[1]);long base=Long.parseLong(first[2]);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(mode,startId==2)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0;boolean beforeStroll=false;long paths=0;
        int support=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag(mode==1?"minecraft:grass_block":"minecraft:stone"));
        for(var s:rows){
            int t=Integer.parseInt(s[3]),id=Integer.parseInt(s[4]);String note=mode+"/"+startId+"/"+base+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");stats.cold++;beforeStroll=false;paths=0;
            }
            eq(ids.get(),id,note+" constructor");sounds.clear();posts.clear();var old=o.mobViews().getFirst();var oldState=o.nativeBlazeGround(ID);
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();var state=o.nativeBlazeGround(ID);
            if(state==null){
                boolean newPath=Boolean.parseBoolean(s[25])&&(oldState==null||!oldState.strolling());
                double sx=value(s[26]),sz=value(s[28]);boolean outer=newPath&&(sx<1||sx>=15||sz<1||sz>=15);
                var actual=new Vec3(value(s[5]),value(s[6]),value(s[7]));
                eq(outer||!ChunkPos.containing(actual.x(),actual.z()).equals(COL),true,note+" actual selected path or movement seam");
                eq(posts.size(),0,note+" no invented event on withdrawal");stats.withdrawals++;
                previous=disk.read(COL).entities();break;
            }
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[5+i]),note+" raw feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[11]),note+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),fnum(s[12]),note+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[13]),note+" head yaw");
            eq(live.ground(),Boolean.parseBoolean(s[14]),note+" ground");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[16]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[17]),note+" native bright/no-action clock");
            var behavior=state.behavior().view(false);
            eq(behavior.hoverTime(),Integer.parseInt(s[18]),note+" native hover clock");
            eq(Float.floatToRawIntBits(behavior.hoverOffset()),fnum(s[19]),note+" native hover offset");
            eq(raw((double).23F),num(s[20]),note+" source movement attribute");
            eq(o.mobGoalTarget(ID),null,note+" no new target");
            boolean around=Boolean.parseBoolean(s[21]);eq(state.idle()!=null,around,note+" native LookAround");
            if(around){eq(state.idle().time(),Integer.parseInt(s[22]),note+" native random look clock");
                eq(raw(state.idle().relX()),num(s[23]),note+" native look x");eq(raw(state.idle().relZ()),num(s[24]),note+" native look z");stats.looks++;}
            boolean strolling=Boolean.parseBoolean(s[25]);eq(state.strolling(),strolling,note+" native Stroll");
            if(strolling){stats.active++;if(!beforeStroll)stats.starts++;}
            else if(beforeStroll)stats.stops++;
            beforeStroll=strolling;
            var target=state.target();
            eq(raw(target==null?0:target.x()+.5),num(s[26]),note+" native Stroll target x");
            eq(raw(target==null?0:target.y()),num(s[27]),note+" native Stroll target y");
            eq(raw(target==null?0:target.z()+.5),num(s[28]),note+" native Stroll target z");
            var nav=state.nav().view();eq(nav.next(),Integer.parseInt(s[29]),note+" native path cursor");
            eq(nav.made(),Long.parseLong(s[30]),note+" native paths made");stats.heldPaths+=(int)(nav.made()-paths);paths=nav.made();
            if(!p.equals(old.position()))stats.motions++;
            eq(posts.size(),Integer.parseInt(s[31]),note+" exact native STEP");
            eq(sounds.size(),Integer.parseInt(s[32]),note+" native sounds");
            for(int i=0;i<sounds.size();i++){
                var a=sounds.get(i);int j=33+4*i;
                eq(a.kind().name(),"minecraft:"+s[j],note+" sound");
                eq(Float.floatToRawIntBits(a.kind().volume()),fnum(s[j+1]),note+" volume");
                eq(Float.floatToRawIntBits(a.pitch()),fnum(s[j+2]),note+" pitch");
                eq(a.kind().source().ordinal(),Integer.parseInt(s[j+3]),note+" native hostile sound source");stats.sounds++;
            }
            for(var event:posts){
                eq(event.event(),"minecraft:step",note+" event");eq(event.source(),ID,note+" source");
                eq(event.feet(),p,note+" physical source position");eq(event.supportState(),support,note+" actual support");stats.steps++;
            }
            previous=disk.read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" actual physical position");eq(saved.get("Motion"),vec(v),note+" actual physical velocity");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[15])),note+" native physical fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" actual body orientation");
            eq(saved.get("Health"),new FloatTag(20),note+" no damage");eq(o.loadedColumns(),holders,note+" no new holder");count++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"actual physical cold final body");stats.cold++;
        return count;
    }

    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockBlazeGroundGoalOwnerTest.class.getResourceAsStream("stock-blaze-ground-goal-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");eq(s.length,33+4*Integer.parseInt(s[32]),"native columns");
                cases.computeIfAbsent(s[0]+"-"+s[1]+"-"+s[2],ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-blaze-ground");int frames=0;var stats=new Stats();
        try{
            for(int mode=0;mode<=2;mode++){
                var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain-"+mode),false,false);
                var registry=VanillaWorldRegistries.v26_4_1().blockStates();
                int support=registry.decode(new StringTag(mode==1?"minecraft:grass_block":"minecraft:stone"));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                    var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                    var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                    for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)floor.set(xp,15,zp,support);
                    var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor));
                    var sky=new NibbleLayer(0);
                    if(mode!=0)for(int y=0;y<16;y++)for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)sky.set(xp,y,zp,xp);
                    changed=changed.withSection(ChunkSectionNbt.create(4).withLight(true,sky).withLight(false,new NibbleLayer(0)));
                    var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));store.write(changed.withTag(new CompoundTag(tags)));
                }
                try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                    level.settleBetweenTicks();
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                    level.settleBetweenTicks();
                    for(var e:cases.entrySet()){
                        if(Integer.parseInt(e.getValue().getFirst()[0])!=mode)continue;
                        if(args.length>0&&!e.getKey().startsWith(args[0]))continue;
                        for(boolean selected:new boolean[]{false,true})frames+=run(level,root.resolve(e.getKey()+"-"+selected),e.getValue(),selected,stats);
                    }
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("stock ordinary grounded Blaze: "+frames+" native physical frames, "+stats.starts+" Stroll starts, "+stats.stops+" stops, "+stats.active+" active, "+stats.heldPaths+" actual paths, "+stats.motions+" movements, "+stats.looks+" idle look, "+stats.steps+" STEP, "+stats.sounds+" sounds, "+stats.cold+" cold, "+stats.withdrawals+" path/body seam withdrawals");
    }
}
