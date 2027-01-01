package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Native co-resident passive stock body ticks, no new overlap/push owner.
 * Real physical held terrain/Anvil and observed source-read turn order.
 */
public final class StockFarmCohortOwnerTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final List<String> SPECIES=List.of("cow","mooshroom","pig","chicken","sheep");
    private static final List<List<String>> COHORTS=List.of(List.of("pig","pig"),List.of("cow","sheep"),
            SPECIES,List.of("chicken","mooshroom","pig"),List.of("cow","sheep"),
            SPECIES,List.of("chicken","mooshroom","pig"),SPECIES,List.of("pig","cow"),SPECIES);
    private static UUID uuid(int slot){return new UUID(3171,80+slot);}
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static float health(String species){return species.equals("sheep")?8:species.equals("chicken")?4:10;}
    private static Vec3 initialPos(int profile,int slot){
        if(profile==8)return new Vec3(slot==0?5.5:8.3,64,8.5);
        if(profile<=1||profile==4)return new Vec3(slot==0?4.5:11.5,64,8.5);
        if(profile==2||profile==5||profile==7||profile==9)return switch(slot){
            case 0->new Vec3(3.5,64,3.5);case 1->new Vec3(12.5,64,3.5);
            case 2->new Vec3(3.5,64,12.5);case 3->new Vec3(12.5,64,12.5);default->new Vec3(8,64,8);
        };
        return switch(slot){case 0->new Vec3(4.5,64,4.5);case 1->new Vec3(11.5,64,4.5);default->new Vec3(8.5,64,12.5);};
    }
    private static int initialAge(int profile,int slot){return switch(profile){
        case 4 -> slot==0?-5:0;
        case 5 -> slot==0||slot==4?-6000:slot==2?-7:0;
        case 6 -> slot==0?-5:slot==1?-10:0;
        case 7 -> slot==0||slot==3?-5:slot==1||slot==4?-6000:-7;
        case 8 -> slot==0?-1:0;
        case 9 -> slot==0?-6000:slot==4?-1247:slot==2?-7:0;
        default -> 0;
    };}
    private static CompoundTag initial(int profile,int slot){
        String species=COHORTS.get(profile).get(slot);
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(uuid(slot)));
        f.put("Pos",vec(initialPos(profile,slot)));f.put("Motion",vec(new Vec3(0,-.08,0)));f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("OnGround",new ByteTag((byte)1));f.put("Health",new FloatTag(health(species)));f.put("Age",new IntTag(initialAge(profile,slot)));
        f.put("ForcedAge",new IntTag(0));f.put("InLove",new IntTag(0));f.put("DeathTime",new ShortTag((short)0));f.put("HurtTime",new ShortTag((short)0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("PortalCooldown",new IntTag(0));
        f.put("Invulnerable",new ByteTag((byte)0));f.put("fall_distance",new DoubleTag(0));f.put("AbsorptionAmount",new FloatTag(0));
        f.put("current_impulse_context_reset_grace_time",new IntTag(0));f.put("CanPickUpLoot",new ByteTag((byte)0));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("LeftHanded",new ByteTag((byte)0));
        if(species.equals("chicken")){f.put("EggLayTime",new IntTag(9000));f.put("IsChickenJockey",new ByteTag((byte)0));}
        if(species.equals("sheep")){f.put("Sheared",new ByteTag((byte)1));f.put("Color",new ByteTag((byte)5));}
        if(species.equals("mooshroom"))f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                        boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                        boolean uncertain,List<Vec3> reads)throws Exception{
        return owner(level,disk,ids,seeds,selected,sounds,posts,uncertain,false,reads);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                         boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                         boolean uncertain,boolean grief,List<Vec3> reads)throws Exception{
        var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain publication");});
        var shapes=MovementShapeCatalog.builtin();var physics=new LiveItemPhysics(level,shapes,-64,320,play,grief,false);
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("terrain drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("terrain event");}
            public void sound(BlockPos p,String id){throw new AssertionError("terrain sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain edit");}
        },new Random(1),1,2,false,true,true);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));if(posts!=null)physics.nativeGroundPosts(posts::add);
        // Test-only transparent observation of the real source-owner
        // read entry order. Every method uses the real held physics,
        // with no synthetic blocks, result overrides or admission.
        LiveItemEntities.World world=physics;
        if(reads!=null)world=(LiveItemEntities.World)java.lang.reflect.Proxy.newProxyInstance(
                LiveItemEntities.World.class.getClassLoader(),new Class<?>[]{LiveItemEntities.World.class,calcite.game.ExperienceOrb.World.class,FarmReadWitnessMarker.class},
                (ignored,method,args)->{
                    if(method.getName().equals("beginNativeResidentReads"))reads.add((Vec3)args[0]);
                    try{return method.invoke(physics,args);}
                    catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}
                });
        var o=new LiveItemEntities(world,disk,ids::incrementAndGet,UUID::randomUUID);
        if(selected){var r=new StockConstructorReservations(seeds,0);if(uncertain)r.uncertain();o.bindNativeSavedConstructorReservations(r);}
        else o.bindBodySeeds(seeds,()->0L);
        o.bindResidentIdleAmbient(sounds::add);o.sunBurning(()->false);
        o.breedingSpawn(v->{throw new AssertionError("new birth authority");});
        for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);if(level.full(c).isPresent())o.activate(c);}
        return o;
    }
    private static long raw(double d){return Double.doubleToRawLongBits(d);}
    private static long num(String n){return Long.parseUnsignedLong(n);}
    private static int fnum(String n){return Integer.parseUnsignedInt(n);}
    private static double value(String n){return Double.longBitsToDouble(num(n));}


    private static StockPigStroll.State state(LiveItemEntities o,String species,UUID id){
        var young=o.nativeFollowParent(id);if(young!=null)return young.stroll();
        return switch(species){
            case "chicken" -> {var v=o.nativeChickenTravel(id);yield v==null?null:v.stroll();}
            case "sheep" -> {var v=o.nativeSheepTravel(id);yield v==null?null:v.stroll();}
            default -> o.nativeFarmStroll(id);
        };
    }
    private static LiveResidentMobs.View view(LiveItemEntities o,int slot){
        return o.mobViews().stream().filter(v->v.uuid().equals(uuid(slot))).findFirst().orElseThrow();
    }
    private static CompoundTag find(List<CompoundTag> rows,int slot){
        return rows.stream().filter(row->LiveItemEntities.uuidTag(uuid(slot)).equals(row.children().get("UUID"))).findFirst().orElseThrow();
    }
    private static calcite.game.Aabb body(String species,Vec3 p){return body(species,p,false);}
    private static calcite.game.Aabb body(String species,Vec3 p,boolean baby){
        double w=species.equals("chicken")?(baby?.3F:.4F):baby?.45F:.9F;
        double h=switch(species){case "chicken"->baby?.4F:.7F;case "pig"->baby?.45F:.9F;case "sheep"->baby?.65F:1.3F;default->baby?.7F:1.4F;};
        return new calcite.game.Aabb(p.x()-w/2,p.y(),p.z()-w/2,p.x()+w/2,p.y()+h,p.z()+w/2);
    }
    private static final class Stats{
        int frames,orderCuts,concurrentSounds,concurrentEvents,cold,motions,meals,starts,steps,sounds,withdrawals,grown,young,growthGuards;
        final int[] bySpecies=new int[SPECIES.size()];
    }
    private static void run(TicketedStockLevel level,Path root,List<String[]> rows,boolean selected,Stats stats)throws Exception{
        var first=rows.getFirst();int profile=Integer.parseInt(first[1]),startId=Integer.parseInt(first[2]);
        long base=Long.parseLong(first[3]);var species=COHORTS.get(profile);int count=species.size();
        var roots=new ArrayList<CompoundTag>();for(int j=0;j<count;j++)roots.add(initial(profile,j));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,roots,0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var reads=new ArrayList<Vec3>();
        // The selected constructor route observes actual read entry order;
        // the direct one also runs the plain concrete physics owner.
        List<Vec3> recorder=selected?reads:null;
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false,recorder);
        var previous=disk.read(COL).entities();var holders=o.loadedColumns();
        for(int at=0;at<rows.size();){
            var order=rows.get(at++);eq(order[0],"O","native actual tick order");
            int t=Integer.parseInt(order[5]),id=Integer.parseInt(order[7]);String note=profile+"/"+startId+"/"+selected+"/"+t;
            eq(Integer.parseInt(order[6]),count,note+" native cohort size");
            if(ids.get()!=id+count-1){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false,recorder);
                eq(disk.read(COL).entities(),previous,note+" exact mid-cohort cold save");stats.cold++;
            }
            var old=new LiveResidentMobs.View[count];var expectedReads=new ArrayList<Vec3>();
            for(int j=0;j<count;j++){
                old[j]=view(o,j);int nativeId=Integer.parseInt(order[7+j]);
                eq(old[j].entity(),nativeId,note+" exact native scheduled order slot "+j);expectedReads.add(old[j].position());
            }
            reads.clear();sounds.clear();posts.clear();
            int blockedGrowth=profile==8&&t==1?0:profile==9&&t==47?4:-1;
            if(blockedGrowth>=0){
                int oldAge=((IntTag)find(previous,blockedGrowth).children().get("Age")).value();
                eq(oldAge,profile==8?-1:-1201,note+" actual native growth boundary input");
            }
            o.tick(List.of(COL),Map.of(COL,1L),t,2);o.flush(t,()->{});
            previous=new ItemEntityAnvil(root).read(COL).entities();eq(previous.size(),count,note+" no co-resident admission");
            if(blockedGrowth>=0){
                var nativeGrown=rows.get(at+blockedGrowth);
                eq(Integer.parseInt(nativeGrown[22]),0,note+" actual native adult transition");
                if(profile==8){
                    var q=old[0].position();var peer=body(species.get(1),old[1].position(),false);
                    var before=LiveItemEntities.dryCarryShell(body(species.getFirst(),q,true)).inflate(0,1,0);
                    var after=LiveItemEntities.dryCarryShell(body(species.getFirst(),q,false)).inflate(0,1,0);
                    eq(before.intersects(peer),false,note+" baby shell remains disjoint");
                    eq(after.intersects(peer),true,note+" adult growth would reach the unowned peer shell");
                }else{
                    eq(Integer.parseInt(nativeGrown[31]),2,note+" actual native meal cut");
                    var event=rows.get(at+count+1);eq(event[0],"E",note+" native events");
                    eq(event[7],"minecraft:eat",note+" actual native late meal growth boundary");
                }
                for(int j=0;j<blockedGrowth;j++){
                    var nativeBefore=rows.get(at+j);
                    eq(view(o,j).position(),new Vec3(value(nativeBefore[9]),value(nativeBefore[10]),value(nativeBefore[11])),note+" earlier completed native body");
                    eq(o.bodyRandomState(uuid(j)).orElseThrow().seed(),num(nativeBefore[20]),note+" earlier completed native RNG");
                }
                for(int j=blockedGrowth;j<count;j++)eq(state(o,species.get(j),uuid(j)),null,note+" original growth fence");
                eq(o.loadedColumns(),holders,note+" no new holders");
                stats.growthGuards++;break;
            }
            int blocked=profile==0&&startId==41&&t==33?0:profile==1&&startId==167&&t==49?1:-1;
            if(blocked>=0){
                // Actual native approach reaches the existing peer shell
                // for the first time; its current earlier/later bodies
                // depend on the true tick order, never a stale frame.
                var n=rows.get(at+blocked);var q=old[blocked].position();
                var nativeEnd=new Vec3(value(n[9]),value(n[10]),value(n[11]));
                var shell=LiveItemEntities.dryCarryShell(body(species.get(blocked),q)
                        .sweep(nativeEnd.x()-q.x(),nativeEnd.y()-q.y(),nativeEnd.z()-q.z())).inflate(0,1,0);
                int peer=1-blocked;var pr=rows.get(at+peer);
                var other=peer<blocked?new Vec3(value(pr[9]),value(pr[10]),value(pr[11])):old[peer].position();
                eq(shell.intersects(body(species.get(peer),other)),true,note+" actual prior-unowned peer shell");
                for(int j=blocked;j<count;j++)eq(state(o,species.get(j),uuid(j)),null,note+" lost receipt does not propagate");
                if(blocked==1){
                    eq(view(o,0).position(),other,note+" earlier completed native turn");
                    eq(o.bodyRandomState(uuid(0)).orElseThrow().seed(),num(pr[20]),note+" earlier native RNG");
                }
                eq(o.loadedColumns(),holders,note+" no holder added by withdrawal");
                stats.withdrawals++;break;
            }
            if(selected){eq(reads,expectedReads,note+" actual held body read order");stats.orderCuts++;}
            for(int j=0;j<count;j++){
                String name=species.get(j);UUID who=uuid(j);var n=rows.get(at++);
                eq(n[0],"P",note+" body row");eq(Integer.parseInt(n[7]),j,note+" body slot");
                var lower=state(o,name,who);if(lower==null)throw new AssertionError(note+" proved cohort body withdrew "+j);
                var live=view(o,j);var p=live.position();var v=live.velocity();
                eq(live.entity(),Integer.parseInt(n[6]),note+" exact entity id");
                var got=new double[]{p.x(),p.y(),p.z(),v.x(),v.y(),v.z()};
                for(int i=0;i<6;i++)eq(raw(got[i]),num(n[9+i]),note+" native feet/delta "+j+"/"+i);
                eq(Float.floatToRawIntBits(live.yaw()),fnum(n[15]),note+" yaw");eq(Float.floatToRawIntBits(live.pitch()),fnum(n[16]),note+" pitch");
                eq(Float.floatToRawIntBits(live.headYaw()),fnum(n[17]),note+" head yaw");eq(live.ground(),Boolean.parseBoolean(n[18]),note+" grounded");
                eq(o.bodyRandomState(who).orElseThrow().seed(),num(n[20]),note+" exact body RNG "+j);
                eq(o.residentIdleTicks(who),Integer.parseInt(n[21]),note+" no-action");
                eq(lower.running(),Boolean.parseBoolean(n[24]),note+" Stroll");
                var target=lower.target();eq(raw(target==null?0:target.x()+.5),num(n[25]),note+" target x");
                eq(raw(target==null?0:target.y()),num(n[26]),note+" target y");eq(raw(target==null?0:target.z()+.5),num(n[27]),note+" target z");
                eq(lower.nav().view().next(),Integer.parseInt(n[28]),note+" native nav cursor");eq(lower.nav().view().made(),Long.parseLong(n[29]),note+" paths");
                var look=lower.look();eq(look!=null,Boolean.parseBoolean(n[35]),note+" native LookAround");
                if(look!=null){eq(look.time(),Integer.parseInt(n[36]),note+" look clock");
                    eq(raw(look.relX()),num(n[37]),note+" look x");eq(raw(look.relZ()),num(n[38]),note+" look z");}
                var parent=o.nativeFollowParent(who);
                if(parent!=null){
                    eq(parent.parent(),null,note+" independent mixed-age parent target");eq(parent.requests(),0L,note+" no invented parent route");
                }
                if(name.equals("sheep")){
                    var eat=o.nativeSheepEat(who);eq(parent!=null?parent.eating():eat.running(),Boolean.parseBoolean(n[30]),note+" EatBlock active");
                    eq(parent!=null?parent.eatRemaining():eat.remaining(),Integer.parseInt(n[31]),note+" EatBlock timer");
                    eq(live.grazing()-old[j].grazing(),Long.parseLong(n[32]),note+" event 10");stats.starts+=Integer.parseInt(n[32]);
                    eq(live.sheared(),Boolean.parseBoolean(n[33]),note+" wool");
                }
                var saved=find(previous,j).children();
                eq(saved.get("Pos"),vec(p),note+" physical feet");eq(saved.get("Motion"),vec(v),note+" physical delta");
                eq(saved.get("fall_distance"),new DoubleTag(value(n[19])),note+" native physical fall");
                eq(saved.get("Rotation"),new ListTag(5,List.of(new FloatTag(live.yaw()),new FloatTag(live.pitch()))),note+" physical rotation");
                eq(saved.get("Health"),new FloatTag(health(name)),note+" health");
                eq(saved.get("Age"),new IntTag(Integer.parseInt(n[22])),note+" physical age");eq(live.baby(),Integer.parseInt(n[22])<0,note+" native age/size");eq(saved.get("InLove"),new IntTag(Integer.parseInt(n[23])),note+" no love");
                if(name.equals("sheep"))eq(saved.get("Sheared"),new ByteTag((byte)(live.sheared()?1:0)),note+" physical wool");
                if(name.equals("chicken"))eq(saved.get("EggLayTime"),new IntTag(Integer.parseInt(n[34])),note+" physical egg timer");
                // Observe the exact existing peer shell at this actual
                // ordered cut, using earlier post-turn and later pre-turn
                // positions. It must remain disjoint for every body.
                var q=old[j].position();boolean grew=old[j].baby()&&!live.baby();
                var shell=LiveItemEntities.dryCarryShell(body(name,q,old[j].baby()&&!grew)
                        .sweep(p.x()-q.x(),p.y()-q.y(),p.z()-q.z())).inflate(0,1,0);
                for(int k=0;k<count;k++)if(k!=j){
                    String peer=species.get(k);var current=k<j?view(o,k):old[k];var pp=current.position();
                    eq(shell.intersects(body(peer,pp,current.baby())),false,note+" disjoint actual peer "+j+"/"+k);
                }
                if(grew)stats.grown++;if(live.baby())stats.young++;
                if(!p.equals(q))stats.motions++;
                stats.frames++;stats.bySpecies[SPECIES.indexOf(name)]++;
            }
            var s=rows.get(at++);eq(s[0],"S",note+" ordered native sounds");eq(sounds.size(),Integer.parseInt(s[6]),note+" exact sound count");
            if(sounds.size()>1)stats.concurrentSounds++;stats.sounds+=sounds.size();
            for(int i=0;i<sounds.size();i++){
                var sound=sounds.get(i);int k=7+i*6;eq(sound.kind().name(),"minecraft:"+s[k],note+" sound");
                eq(Float.floatToRawIntBits(sound.kind().volume()),fnum(s[k+1]),note+" volume");
                eq(Float.floatToRawIntBits(sound.pitch()),fnum(s[k+2]),note+" pitch");
                eq(sound.at(),new Vec3(value(s[k+3]),value(s[k+4]),value(s[k+5])),note+" native sound position");
            }
            var e=rows.get(at++);eq(e[0],"E",note+" ordered native events");eq(posts.size(),Integer.parseInt(e[6]),note+" exact events");
            if(posts.size()>1)stats.concurrentEvents++;
            int grass=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"));
            for(int i=0;i<posts.size();i++){
                var post=posts.get(i);int k=7+i*5;eq(post.event(),e[k],note+" event");eq(post.source(),uuid(Integer.parseInt(e[k+1])-id),note+" event source");
                eq(post.feet(),new Vec3(value(e[k+2]),value(e[k+3]),value(e[k+4])),note+" event position");
                eq(post.supportState(),e[k].equals("minecraft:eat")||e[k].equals("minecraft:flap")?-1:grass,note+" support");
                if(e[k].equals("minecraft:eat"))stats.meals++;if(e[k].equals("minecraft:step"))stats.steps++;
            }
            eq(o.loadedColumns(),holders,note+" no new holder");
        }
        o.unload(COL);o=owner(level,new ItemEntityAnvil(root),ids,seeds,selected,sounds,posts,false,recorder);
        eq(new ItemEntityAnvil(root).read(COL).entities(),previous,"cold physical complete cohort");stats.cold++;
    }
    private static void guardControls(TicketedStockLevel level,Path root)throws Exception{
        for(String control:List.of("overlap","airborne-peer","cooldown-peer","no-ai-peer","loot-peer","other-column","opaque-row","loose-item","sheep-grief")){
            int profile=control.equals("sheep-grief")?1:0;var names=COHORTS.get(profile);
            var rows=new ArrayList<CompoundTag>();rows.add(initial(profile,0));
            var peer=new LinkedHashMap<>(initial(profile,1).children());
            switch(control){
                case "overlap" -> peer.put("Pos",vec(new Vec3(6,64,8.5)));
                case "airborne-peer" -> {peer.put("Pos",vec(new Vec3(11.5,66,8.5)));peer.put("OnGround",new ByteTag((byte)0));}
                case "cooldown-peer" -> peer.put("Age",new IntTag(25));
                case "no-ai-peer" -> peer.put("NoAI",new ByteTag((byte)1));
                case "loot-peer" -> peer.put("CanPickUpLoot",new ByteTag((byte)1));
                case "other-column" -> peer.put("Pos",vec(new Vec3(18.5,64,8.5)));
                default -> {}
            }
            if(!control.equals("other-column"))rows.add(new CompoundTag(peer));
            if(control.equals("opaque-row")||control.equals("loose-item")){
                var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag(control.equals("loose-item")?"minecraft:item":"minecraft:armor_stand"));
                f.put("UUID",LiveItemEntities.uuidTag(uuid(2)));f.put("Pos",vec(new Vec3(8.5,64,8.5)));f.put("Motion",vec(new Vec3(0,0,0)));
                if(control.equals("loose-item")){
                    f.put("Age",new ShortTag((short)0));f.put("Health",new ShortTag((short)5));
                    f.put("PickupDelay",new ShortTag((short)10));f.put("Item",new CompoundTag(Map.of("id",new StringTag("minecraft:stone"),"count",new IntTag(1))));
                }
                rows.add(new CompoundTag(f));
            }
            var disk=new ItemEntityAnvil(root.resolve(control));disk.initializeIfAbsent(COL,rows,0,()->{});
            if(control.equals("other-column"))disk.initializeIfAbsent(new ChunkPos(1,0),List.of(new CompoundTag(peer)),0,()->{});
            var o=owner(level,disk,new AtomicInteger(3982),new RegionCounters.Seeds(1785L,0),true,
                    new ArrayList<>(),new ArrayList<>(),false,control.equals("sheep-grief"),null);
            if(control.equals("loose-item"))eq(o.views().size(),1,control+" actual item owner");
            var held=o.loadedColumns();var active=control.equals("other-column")?List.of(COL,new ChunkPos(1,0)):List.of(COL);
            o.tick(active,Map.of(COL,1L,new ChunkPos(1,0),2L),1,2);o.flush(1,()->{});
            eq(state(o,names.getFirst(),uuid(0)),null,control+" first private receipt withdrawn");
            eq(state(o,names.get(1),uuid(1)),null,control+" peer private receipt withdrawn");
            eq(o.loadedColumns(),held,control+" no new holders");
            eq(disk.read(COL).entities().size(),rows.size(),control+" actual original rows retained");
            if(control.equals("other-column"))eq(disk.read(new ChunkPos(1,0)).entities().size(),1,control+" neighboring body retained");
            for(var c:active)o.unload(c);
        }
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        boolean mixed=args.length>0&&(args[0].equals("mixed-age")||args[0].matches("[4-9]/.*"));
        String source=mixed?"stock-farm-mixed-cohort-source.tsv":"stock-farm-cohort-source.tsv";
        try(var in=Objects.requireNonNull(StockFarmCohortOwnerTest.class.getResourceAsStream(source))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var s=line.split(" ");cases.computeIfAbsent(String.join("/",Arrays.copyOfRange(s,1,5)),ignored->new ArrayList<>()).add(s);
            }
        }
        var root=Files.createTempDirectory("stock-farm-cohort");var stats=new Stats();
        try{
            var store=new StockAnimalStepOwnerTest.Store(root.resolve("terrain"),false,false);
            var registry=VanillaWorldRegistries.v26_4_1().blockStates();int grass=registry.decode(new StringTag("minecraft:grass_block"));
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){
                var c=new ChunkPos(x,z);store.load(c);var doc=store.read(c).orElseThrow();var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,registry.size(),0);
                for(int xp=0;xp<16;xp++)for(int zp=0;zp<16;zp++)floor.set(xp,15,zp,grass);
                var changed=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),registry,floor));
                var tags=new LinkedHashMap<>(changed.tag().children());tags.put("isLightOn",new ByteTag((byte)1));
                store.write(changed.withTag(new CompoundTag(tags)));
            }
            try(var level=TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                level.settleBetweenTicks();
                for(var e:cases.entrySet()){
                    if(args.length>0&&!args[0].equals("mixed-age")&&!e.getKey().startsWith(args[0]))continue;
                    for(boolean selected:new boolean[]{false,true})run(level,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,stats);
                }
                if(args.length==0)guardControls(level,root.resolve("guard-controls"));
                if(args.length>0&&args[0].equals("mixed-age")){
                    // A real compatible active adult is NOT an
                    // independent mixed-age peer. Keep the previous
                    // still-parent/other exact source boundary.
                    var first=new LinkedHashMap<>(initial(4,0).children());first.put("Age",new IntTag(-6000));
                    var second=new LinkedHashMap<>(first);second.put("UUID",LiveItemEntities.uuidTag(uuid(1)));second.put("Age",new IntTag(0));
                    second.put("Pos",vec(new Vec3(11.5,64,8.5)));
                    var disk=new ItemEntityAnvil(root.resolve("compatible-active-kin"));
                    disk.initializeIfAbsent(COL,List.of(new CompoundTag(first),new CompoundTag(second)),0,()->{});
                    var o=owner(level,disk,new AtomicInteger(0),new RegionCounters.Seeds(1785L,0),true,
                            new ArrayList<>(),new ArrayList<>(),false,null);var held=o.loadedColumns();
                    o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
                    eq(state(o,"cow",uuid(0)),null,"active kin FollowParent remains outside mixed cohort");
                    eq(state(o,"cow",uuid(1)),null,"active kin counterpart remains outside mixed cohort");
                    eq(disk.read(COL).entities().size(),2,"actual admitted kin retained");eq(o.loadedColumns(),held,"kin holder fence");
                    o.unload(COL);
                }
            }
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        if(args.length==0){
            eq(cases.size(),11,"actual native cohort routes");eq(stats.frames,3520,"all accepted physical cohort frames");
            eq(stats.orderCuts,640,"observed native/Java complete body order cuts");eq(stats.cold,30,"physical cold cohort reopens");
            eq(stats.withdrawals,4,"actual ordered shell refusals");
            if(stats.meals==0||stats.motions==0||stats.concurrentSounds==0)throw new AssertionError("missing real meals/motion/ordered multiple sounds");
        }
        if(args.length>0&&args[0].equals("mixed-age")){
            eq(cases.size(),10,"actual native mixed and guard cases");
            eq(stats.frames,4060,"all accepted mixed body frames");eq(stats.orderCuts,526,"complete mixed observed turn orders");
            eq(stats.cold,28,"mixed physical cold reopens");eq(stats.growthGuards,4,"actual grown-shell and late meal guards");
            eq(stats.grown,30,"native natural size changes");
            if(stats.meals==0||stats.young==0||stats.concurrentSounds==0)throw new AssertionError("missing young body/EAT/order coverage");
        }
        System.out.println("stock farm cohort "+stats.frames+" physical body frames "+Arrays.toString(stats.bySpecies)+", "+stats.orderCuts+" observed ordered cuts, "+
                stats.cold+" cold cohort reopens, "+stats.motions+" moves, "+stats.steps+" steps, "+stats.starts+" EatBlock starts, "+stats.meals+" meals, "+stats.sounds+
                " sounds; "+stats.concurrentSounds+" multiple-sound and "+stats.concurrentEvents+" multiple-event turns; "+stats.withdrawals+" actual peer-shell withdrawals, "+stats.grown+" natural growth cuts, "+stats.young+" still-young frames, "+stats.growthGuards+" actual growth-boundary refusals");
        if(args.length==0)main("mixed-age");
    }
}

// Keep the observer proxy in the runtime package for package-private source receipts.
interface FarmReadWitnessMarker {}
