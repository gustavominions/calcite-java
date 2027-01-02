package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Aabb;
import static calcite.game.AuthoritativeMovement.*;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Actual ordinary stock farm Tempt transitions with retained native lower goals and cooldowns. */
public final class StockTerraceTemptOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,91),PEER=new UUID(3171,100);
    private static final Vec3 PLAYER=new Vec3(14,64,8.5),ZERO=new Vec3(0,0,0);
    private static final Vec3 START=new Vec3(8.5,64,8.5);
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static String family(int species){return switch(species){case 0->"minecraft:cow";case 1->"minecraft:pig";case 2->"minecraft:mooshroom";default->throw new IllegalArgumentException();};}
    private static CompoundTag initial(int species){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(family(species)));
        f.put("UUID",LiveItemEntities.uuidTag(ID));f.put("Pos",vec(START));
        f.put("Motion",vec(new Vec3(0,-0.0784000015258789,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(10));f.put("Age",new IntTag(0));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(species==2)f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static void observer(LiveItemEntities owner,long bits){
        int hand=(bits&1)!=0?StockItemData.id("minecraft:wheat"):(bits&4)!=0?StockItemData.id("minecraft:carrot"):-1;
        int stick=(bits&2)!=0?StockItemData.id("minecraft:carrot_on_a_stick"):-1;
        var state=new Snapshot(new Physics(PLAYER,ZERO,true,false,false,false,null,false),new Angles(0,0),
                Profile.SURVIVAL,PLAYER,PLAYER,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(PEER,100,state,hand,stick);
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
    private static final class Stats{
        int starts,ticks,ends,switches,food,stick,cooldown,reacquire,stroll,gaze,preempted,steps,cold,withdrawals,identity,transfers,air,airStops,airTransfers,landings;
    }
    private static int run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,Stats stats,int scene)throws Exception{
        var first=rows.getFirst();int species=Integer.parseInt(first[0]),mode=Integer.parseInt(first[1]),startId=Integer.parseInt(first[2]);
        long base=Long.parseLong(first[3]);
        int stop=mode==0?(species==1?1:0):(scene==2?(species==1?41:47):(species==1?35:41))-(startId-1);
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(species)),0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false);var previous=disk.read(COL).entities();
        var holders=o.loadedColumns();int count=0;boolean withdrawn=false,priorLower=false,priorTemptMotion=false;
        ResidentTemptGoal.Kind beforeKind=null;boolean hadStop=false;
        for(var s:rows){
            int t=Integer.parseInt(s[4]),id=Integer.parseInt(s[5]);String note=family(species)+"/"+mode+"/"+startId+"/"+base+"/"+selected+"/"+t;
            if(ids.get()!=id){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false);
                eq(disk.read(COL).entities(),previous,note+" exact cold body");stats.cold++;
                beforeKind=null;priorLower=false;priorTemptMotion=false;hadStop=false;
            }
            eq(ids.get(),id,note+" constructor");sounds.clear();posts.clear();observer(o,Long.parseLong(s[32]));
            var old=o.mobViews().getFirst();var oldState=o.nativeFarmStroll(ID);
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            var live=o.mobViews().getFirst();var p=live.position();var v=live.velocity();
            var state=o.nativeFarmStroll(ID);boolean oldMotion=o.nativeGroundMotion(ID);
            if(t==stop){
                eq(state,null,note+" exact held withdrawal");
                eq(oldMotion,false,note+" no substitute source body");
                if(stop==1){
                    // An initially tempting pig never entered the prior
                    // continuous native body lane. Do not invent an
                    // observed lower-goal transition or new actor source.
                    eq(Boolean.parseBoolean(s[33]),true,note+" native already tempting initial pig");
                }else{
                    var nativeAt=new Vec3(value(s[6]),value(s[7]),value(s[8]));var before=old.position();double w=.9F,h=species==1?.9F:1.4F;
                    var body=new Aabb(before.x()-w/2,before.y(),before.z()-w/2,before.x()+w/2,before.y()+h,before.z()+w/2);
                    var shell=LiveItemEntities.dryCarryShell(body.sweep(nativeAt.x()-before.x(),nativeAt.y()-before.y(),nativeAt.z()-before.z())).inflate(0,1,0);
                    double r=(double).6F/2;
                    var peer=new Aabb(PLAYER.x()-r,PLAYER.y(),PLAYER.z()-r,PLAYER.x()+r,PLAYER.y()+1.8F,PLAYER.z()+r);
                    eq(shell.intersects(peer),true,note+" actual prior held peer shell");
                }
                eq(posts.size(),0,note+" no fabricated event on withdrawal");
                eq(o.loadedColumns(),holders,note+" no new admitted holder");
                stats.withdrawals++;withdrawn=true;previous=disk.read(COL).entities();break;
            }
            if(state==null&&!oldMotion)throw new AssertionError(note+" unexpectedly lost exact held Tempt source");
            if(state!=null&&priorTemptMotion){stats.transfers++;if(!old.ground())stats.airTransfers++;}
            if(!live.ground())stats.air++;
            var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
            for(int i=0;i<6;i++)eq(raw(got[i]),num(s[6+i]),note+" native feet/delta "+i);
            eq(Float.floatToRawIntBits(live.yaw()),fnum(s[12]),note+" yaw");
            eq(Float.floatToRawIntBits(live.pitch()),fnum(s[13]),note+" pitch");
            eq(Float.floatToRawIntBits(live.headYaw()),fnum(s[14]),note+" head yaw");
            eq(live.ground(),Boolean.parseBoolean(s[15]),note+" ground");
            eq(o.bodyRandomState(ID).orElseThrow().seed(),num(s[17]),note+" exact body stream");
            eq(o.residentIdleTicks(ID),Integer.parseInt(s[18]),note+" native no-action time");
            boolean looking=Boolean.parseBoolean(s[19]),around=Boolean.parseBoolean(s[22]),stroll=Boolean.parseBoolean(s[26]);
            var nav=state==null?o.nativeGroundFollow(ID):state.nav().view();
            eq(state!=null&&state.playerLook()!=null,looking,note+" lower LookAtPlayer");
            if(looking){
                eq(state.playerLook().who(),PEER,note+" actual looked-at player identity");
                eq(state.playerLook().entity(),Integer.parseInt(s[20]),note+" native gaze target id");
                eq(state.playerLook().remaining(),Integer.parseInt(s[21]),note+" native gaze clock");stats.gaze++;
            }
            eq(state!=null&&state.look()!=null,around,note+" lower LookAround");
            if(around){eq(state.look().time(),Integer.parseInt(s[23]),note+" native random look clock");
                eq(raw(state.look().relX()),num(s[24]),note+" native random look x");
                eq(raw(state.look().relZ()),num(s[25]),note+" native random look z");}
            eq(state!=null&&state.running(),stroll,note+" lower Stroll");
            if(stroll)stats.stroll++;
            var target=state==null?null:state.target();
            eq(raw(target==null?0:target.x()+.5),num(s[27]),note+" Stroll target x");
            eq(raw(target==null?0:target.y()),num(s[28]),note+" Stroll target y");
            eq(raw(target==null?0:target.z()+.5),num(s[29]),note+" Stroll target z");
            eq(nav.next(),Integer.parseInt(s[30]),note+" native path cursor");
            eq(nav.made(),Long.parseLong(s[31]),note+" native paths made");
            var tempt=o.nativeFarmTemptView(ID);
            boolean food=Boolean.parseBoolean(s[33]),stick=Boolean.parseBoolean(s[36]);
            ResidentTemptGoal.Kind kind=food?ResidentTemptGoal.Kind.FOOD:stick?ResidentTemptGoal.Kind.STICK:null;
            eq(tempt.running(),kind,note+" native tempting goal");
            eq(tempt.player(),kind==null?null:PEER,note+" native actual tempting target");
            eq(Integer.parseInt(s[35]),food?100:-1,note+" native food target");eq(Integer.parseInt(s[38]),stick?100:-1,note+" native stick target");
            eq(tempt.foodCalm(),Integer.parseInt(s[34]),note+" native food calm");
            eq(tempt.stickCalm(),Integer.parseInt(s[37]),note+" native stick calm");
            if(tempt.foodCalm()>0||tempt.stickCalm()>0)stats.cooldown++;
            if(kind!=null){stats.ticks++;if(food)stats.food++;else stats.stick++;}
            if(beforeKind!=kind){
                if(beforeKind!=null){stats.ends++;hadStop=true;if(!old.ground())stats.airStops++;}
                if(kind!=null){stats.starts++;if(hadStop)stats.reacquire++;if(priorLower)stats.preempted++;}
                if(beforeKind!=null&&kind!=null)stats.switches++;
            }
            beforeKind=kind;priorLower=looking||around||stroll;priorTemptMotion=oldMotion;
            stats.landings+=Integer.parseInt(s[s.length-1]);
            eq(posts.size(),Integer.parseInt(s[39])+Integer.parseInt(s[s.length-1]),note+" exact native STEP/HIT_GROUND posts");
            eq(sounds.size(),Integer.parseInt(s[40]),note+" native sounds");
            for(int i=0;i<sounds.size();i++){
                var a=sounds.get(i);int j=41+3*i;
                eq(a.kind().name(),"minecraft:"+s[j],note+" sound");
                eq(Float.floatToRawIntBits(a.kind().volume()),fnum(s[j+1]),note+" volume");
                eq(Float.floatToRawIntBits(a.pitch()),fnum(s[j+2]),note+" sound pitch");
            }
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(var event:posts){
                eq(event.event(),posts.indexOf(event)<Integer.parseInt(s[39])?"minecraft:step":"minecraft:hit_ground",note+" event");eq(event.source(),ID,note+" source");
                eq(event.feet(),p,note+" position");eq(event.supportState(),grass,note+" support");stats.steps++;
            }
            previous=disk.read(COL).entities();var saved=previous.getFirst().children();
            eq(saved.get("Pos"),vec(p),note+" actual physical position");eq(saved.get("Motion"),vec(v),note+" actual physical velocity");
            eq(saved.get("fall_distance"),new DoubleTag(value(s[16])),note+" native fall");
            eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" actual body orientation");
            eq(o.loadedColumns(),holders,note+" no new holder");count++;
        }
        if(!withdrawn){
            o.forgetPlayer(100);observer(o,Long.parseLong(rows.getLast()[32]));
            int t=Integer.parseInt(rows.getLast()[4])+1;o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            eq(o.nativeFarmStroll(ID),null,"private stream retires on same-player re-enrolment");
            previous=disk.read(COL).entities();eq(previous.size(),1,"ordinary stock body remains");stats.identity++;
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"actual physical cold final body");stats.cold++;
        return count;
    }
    private static int floorY(int scene,int x){
        boolean ridge=scene<2?x>=7&&x<=9:x>=10&&x<=11;
        return ridge?(scene%2==0?64:62):63;
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        try(var in=Objects.requireNonNull(StockTerraceTemptOwnerTest.class.getResourceAsStream("stock-retained-farm-terrace-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var all=line.split(" ");if(!all[0].equals("tempt"))continue;
                var s=Arrays.copyOfRange(all,2,all.length);
                eq(s.length,42+3*Integer.parseInt(s[40]),"native columns");
                cases.computeIfAbsent(all[1]+"/"+s[0]+"/"+s[1]+"/"+s[2]+"/"+s[3],ignored->new ArrayList<>()).add(s);
            }
        }
        int frames=0;var stats=new Stats();
        var root=Files.createTempDirectory("stock-retained-farm-terrace");
        try{
            for(int scene=2;scene<4;scene++){
                String prefix=scene+"/";
                if(args.length>0&&!args[0].startsWith(prefix))continue;
                var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"+scene),false,false);
                var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                    var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();
                    var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                    var upper=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                    for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)for(int y=60;y<=floorY(scene,x*16+xp);y++)
                        (y>=64?upper:floor).set(xp,y&15,zp,grass);
                    var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor))
                            .withSection(ChunkSectionNbt.create(4).withPalette(upper.kind(),registry,upper));
                    var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                    store.write(changed.withTag(new CompoundTag(tags)));
                }
                try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                    level.settleBetweenTicks();
                    for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                    level.settleBetweenTicks();
                    for(var e:cases.entrySet()){
                        if(!e.getKey().startsWith(prefix)||args.length>0&&!e.getKey().startsWith(args[0]))continue;
                        for(boolean selected:new boolean[]{false,true}){
                            frames+=run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,stats,scene);
                        }
                        System.out.println(e.getKey()+" finished");
                    }
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        if(args.length==0){
            eq(cases.size(),24,"native path routes");eq(frames,2892,"native accepted frames");
            eq(stats.air,240,"native airborne frames");eq(stats.airStops,16,"native airborne Tempt stops");
            eq(stats.landings,40,"native landings");eq(stats.withdrawals,32,"prior peer/constructor withdrawals");
            eq(stats.identity,16,"same player re-enrolment withdrawals");eq(stats.airTransfers,16,"actual old Tempt owner transfers in air");
        }
        System.out.println("stock retained tempt terrace: "+frames+" exact native physical frames; "+stats.air+" airborne, "
                +stats.airStops+" airborne stops, "+stats.airTransfers+" airborne owner transfers, "+stats.landings+" landings, "+stats.withdrawals+" preserved withdrawals");
    }
}
