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
            SPECIES,List.of("chicken","mooshroom","pig"),SPECIES,List.of("pig","cow"),SPECIES,
            List.of("cow","cow"),List.of("mooshroom","mooshroom"),List.of("pig","pig"),List.of("chicken","chicken"),List.of("sheep","sheep"),
            List.of("cow","cow"),List.of("mooshroom","mooshroom"),List.of("pig","pig"),List.of("chicken","chicken"),List.of("sheep","sheep"));
    private static UUID uuid(int slot){return new UUID(3171,80+slot);}
    private static void eq(Object a,Object b,String note){if(!Objects.equals(a,b))throw new AssertionError(note+": "+a+" != "+b);}
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static float health(String species){return species.equals("sheep")?8:species.equals("chicken")?4:10;}
    private static Vec3 initialPos(int profile,int slot){
        if(profile==8)return new Vec3(slot==0?5.5:8.3,64,8.5);
        if(profile>=10||profile<=1||profile==4)return new Vec3(slot==0?4.5:11.5,64,8.5);
        if(profile==2||profile==5||profile==7||profile==9)return switch(slot){
            case 0->new Vec3(3.5,64,3.5);case 1->new Vec3(12.5,64,3.5);
            case 2->new Vec3(3.5,64,12.5);case 3->new Vec3(12.5,64,12.5);default->new Vec3(8,64,8);
        };
        return switch(slot){case 0->new Vec3(4.5,64,4.5);case 1->new Vec3(11.5,64,4.5);default->new Vec3(8.5,64,12.5);};
    }
    private static int initialAge(int profile,int slot){
        if(profile>=10)return slot==(profile<15?0:1)?-6000:0;
        return switch(profile){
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
        return owner(level,disk,ids,seeds,selected,sounds,posts,uncertain,grief,reads,null,null);
    }
    private static LiveItemEntities owner(TicketedStockLevel level,ItemEntityAnvil disk,AtomicInteger ids,RegionCounters.Seeds seeds,
                                         boolean selected,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> posts,
                                         boolean uncertain,boolean grief,List<Vec3> reads,List<Vec3> parentTargets,AtomicInteger refusedStroll)throws Exception{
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
                    if(parentTargets!=null&&method.getName().equals("nativeParentTarget"))parentTargets.add((Vec3)args[0]);
                    try{
                        var result=method.invoke(physics,args);
                        if(refusedStroll!=null&&method.getName().equals("nativeDryFarmStrollSelect")&&result==null)refusedStroll.incrementAndGet();
                        return result;
                    }catch(java.lang.reflect.InvocationTargetException failure){throw failure.getCause();}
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
        int frames,orderCuts,concurrentSounds,concurrentEvents,cold,motions,meals,starts,steps,sounds,withdrawals,grown,young,growthGuards,edits,pathHits,nodes,repathWithdrawals,immediateRepaths,detours,delayedQueued,delayedRetries,parentRequests,parentMoves,parentRetargets,adultMoves,parentEarlier,parentLater,parentStops,parentGeometryRefusals,parentShellRefusals;
        final int[] bySpecies=new int[SPECIES.size()],hitsBySpecies=new int[SPECIES.size()];
    }
    private static void run(TicketedStockLevel level,StockAnimalStepOwnerTest.Store store,Path root,List<String[]> rows,boolean selected,Stats stats,boolean repath,java.util.concurrent.atomic.AtomicLong clock)throws Exception{
        var first=rows.getFirst();int profile=Integer.parseInt(first[1]),startId=Integer.parseInt(first[2]);
        long base=Long.parseLong(first[3]);var species=COHORTS.get(profile);int count=species.size();
        boolean activeKin=profile>=10;int childSlot=profile<15?0:1,adultSlot=1-childSlot;
        long requested=0L;Vec3 priorParent=null;BlockPos priorTarget=null;
        var parentTargets=new ArrayList<Vec3>();var refusedStroll=new AtomicInteger();
        var roots=new ArrayList<CompoundTag>();for(int j=0;j<count;j++)roots.add(initial(profile,j));
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,roots,0,()->{});
        var ids=new AtomicInteger(startId-1);var seeds=new RegionCounters.Seeds(base,0);
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var posts=new ArrayList<LiveItemPhysics.GroundLanding>();var reads=new ArrayList<Vec3>();
        // The selected constructor route observes actual read entry order;
        // the direct one also runs the plain concrete physics owner.
        List<Vec3> recorder=selected?reads:null;
        var o=owner(level,disk,ids,seeds,selected,sounds,posts,false,false,recorder,activeKin&&selected?parentTargets:null,activeKin&&selected?refusedStroll:null);
        var previous=disk.read(COL).entities();var holders=o.loadedColumns();
        var changedCells=new LinkedHashMap<BlockPos,Integer>();
        var editor=new LivePlayWorld(level,true,e->{});
        var actualOwner=new java.util.concurrent.atomic.AtomicReference<>(o);
        if(repath)editor.bindPassiveFarmShapes(e->actualOwner.get().passiveFarmShapeChanged(e));
        boolean carry=first[0].equals("C");
        turns:for(int at=0;at<rows.size();){
            String[] edit=carry?rows.get(at++):null;
            var order=rows.get(at++);eq(order[0],"O","native actual tick order");
            int t=Integer.parseInt(order[5]),id=Integer.parseInt(order[7]);clock.set(t);String note=profile+"/"+startId+"/"+selected+"/"+t;
            eq(Integer.parseInt(order[6]),count,note+" native cohort size");
            if(ids.get()!=id+count-1){
                o.unload(COL);disk=new ItemEntityAnvil(root);o=owner(level,disk,ids,seeds,selected,sounds,posts,false,false,recorder,activeKin&&selected?parentTargets:null,activeKin&&selected?refusedStroll:null);
                actualOwner.set(o);requested=0L;priorParent=null;priorTarget=null;
                eq(disk.read(COL).entities(),previous,note+" exact mid-cohort cold save");stats.cold++;
            }
            var old=new LiveResidentMobs.View[count];var expectedReads=new ArrayList<Vec3>();
            for(int j=0;j<count;j++){
                old[j]=view(o,j);int nativeId=Integer.parseInt(order[7+j]);
                eq(old[j].entity(),nativeId,note+" exact native scheduled order slot "+j);expectedReads.add(old[j].position());
            }
            if(edit!=null&&edit[6].equals("1")){
                var cell=new BlockPos(Integer.parseInt(edit[7]),Integer.parseInt(edit[8]),Integer.parseInt(edit[9]));
                int before=Integer.parseInt(edit[10]),after=Integer.parseInt(edit[11]);
                int hits=0;
                for(int j=0;j<count;j++){
                    var lower=state(o,species.get(j),uuid(j));
                    if(lower==null||lower.nav().done()||repath&&lower.nav().waiting())continue;
                    var remaining=lower.nav().view().remaining();
                    var end=remaining.getLast();var pos=old[j].position();
                    double dx=cell.x()+.5-(end.x()+pos.x())/2;
                    double dy=cell.y()+.5-(end.y()+pos.y())/2;
                    double dz=cell.z()+.5-(end.z()+pos.z())/2;
                    double left=remaining.size();
                    if(dx*dx+dy*dy+dz*dz<left*left){hits++;stats.hitsBySpecies[SPECIES.indexOf(species.get(j))]++;}
                }
                eq(hits,Integer.parseInt(edit[12]),note+" native actual current recompute sphere hits");
                if(!repath&&after!=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:grass_block"))&&hits==0)throw new AssertionError("unexercised shape edit");
                var col=new ChunkPos(cell.x()>>4,cell.z()>>4);
                var chunk=level.editable(col).orElseThrow().world();
                long general=chunk.blockVersion(),farm=chunk.stockFarmPathVersion();
                eq(level.block(cell).orElseThrow(),before,note+" actual old material");
                var beforePaths=new ArrayList<String>();var pendingBefore=level.pendingResidentReadRows();
                var beforeLifetimes=new ArrayList<StockGroundFollow.Lifetime>();
                if(repath)for(int j=0;j<count;j++){
                    var nav=state(o,species.get(j),uuid(j)).nav();
                    beforePaths.add(nav.snapshotForTest());beforeLifetimes.add(nav.lifetime());
                }
                if(repath)eq(editor.directStockReplace(cell,before,after,null,true),true,note+" actual strict command edit");
                else eq(editor.replace(cell,after,2).isPresent(),true,note+" actual owned material edit");
                editor.flush();
                eq(chunk.blockVersion(),general+1,note+" general change still recorded");
                eq(chunk.stockFarmPathVersion(),repath?general+1:farm,note+" actual farm path geometry version");
                if(repath){
                    for(int j=0;j<count;j++){
                        var state=state(o,species.get(j),uuid(j));
                        String got=state.nav().snapshotForTest(),prior=beforePaths.get(j);
                        eq(got,edit[13+j],note+" actual synchronous native navigation state "+j);
                        if(!got.substring(0,got.indexOf(',')).equals(prior.substring(0,prior.indexOf(',')))){
                            stats.immediateRepaths++;
                            // The actual direct edit replaced a live path at
                            // this precise native-observed cursor. Its old
                            // brain PATH identity retains only these two nodes.
                            var oldLife=beforeLifetimes.get(j);var nextLife=state.nav().lifetime();
                            if(oldLife.id()==null||Objects.equals(oldLife.id(),nextLife.id()))throw new AssertionError(note+" recompute retained old path id");
                            eq(nextLife.aboutPath(oldLife.id()),oldLife.about(),note+" immediate released path cursor");
                            eq(nextLife.nodesOf(oldLife.id()),null,note+" immediate released identity has no full path");
                            if(!got.substring(got.indexOf("nodes=")).equals(prior.substring(prior.indexOf("nodes="))))stats.detours++;
                        }
                        if(!prior.contains("delayed=true")&&state.nav().waiting())stats.delayedQueued++;
                    }
                    eq(level.pendingResidentReadRows(),pendingBefore,note+" real direct recalc issues no new UNKNOWN");
                }
                var cold=SavedChunkFeed.decodeStock(store.read(col).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS).world();
                eq(cold.block(cell.x()&15,cell.y(),cell.z()&15),after,note+" physical saved material");
                changedCells.putIfAbsent(cell,before);
                stats.edits++;stats.pathHits+=hits;
            }
            boolean[] waitingBefore=new boolean[count];long[] lastBefore=new long[count];
            var beforeTurnLife=new StockGroundFollow.Lifetime[count];
            if(repath)for(int j=0;j<count;j++){
                var prior=state(o,species.get(j),uuid(j));if(prior==null)continue;
                var nav=prior.nav();waitingBefore[j]=nav.waiting();lastBefore[j]=nav.lastRecompute();
                beforeTurnLife[j]=nav.lifetime();
            }
            var expectedParentTargets=new ArrayList<Vec3>();
            if(activeKin){
                var child=rows.get(at+childSlot);var nativeAdult=rows.get(at+adultSlot);
                int nativeId=Integer.parseInt(child[6]),nativeAge=Integer.parseInt(child[21]);
                boolean full=nativeAge==1||((nativeAge+nativeId)&1)==0;
                if(full&&Boolean.parseBoolean(child[child.length-1])&&Integer.parseInt(child[child.length-2])==5){
                    var target=adultSlot<childSlot?new Vec3(value(nativeAdult[9]),value(nativeAdult[10]),value(nativeAdult[11])):old[adultSlot].position();
                    expectedParentTargets.add(target);requested++;stats.parentRequests++;
                    if(priorParent!=null&&!target.equals(priorParent))stats.parentMoves++;
                    var cell=new BlockPos((int)Math.floor(target.x()),(int)Math.floor(target.y()),(int)Math.floor(target.z()));
                    if(priorTarget!=null&&!priorTarget.equals(cell))stats.parentRetargets++;
                    if(adultSlot<childSlot)stats.parentEarlier++;else stats.parentLater++;
                    priorParent=target;priorTarget=cell;
                }
            }
            reads.clear();sounds.clear();posts.clear();parentTargets.clear();refusedStroll.set(0);
            boolean kinGeometry=activeKin&&profile==18&&(startId==59&&t==16||startId==57&&t==27);
            boolean kinShell=activeKin&&profile==10&&startId==12&&t==48;
            var parentBeforeTurn=activeKin?o.nativeFollowParent(uuid(childSlot)):null;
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
            if(selected&&!kinGeometry&&!kinShell){
                eq(reads,expectedReads,note+" actual held body read order");stats.orderCuts++;
                if(activeKin)eq(parentTargets,expectedParentTargets,note+" actual current native parent feet in body order");
            }
            if(kinShell){
                var n=rows.get(at);var q=old[0].position();var end=new Vec3(value(n[9]),value(n[10]),value(n[11]));
                var shell=LiveItemEntities.dryCarryShell(body(species.getFirst(),q,true)
                        .sweep(end.x()-q.x(),end.y()-q.y(),end.z()-q.z())).inflate(0,1,0);
                eq(shell.intersects(body(species.get(1),old[1].position(),false)),true,note+" actual approaching parent reaches original shell");
                eq(state(o,species.getFirst(),uuid(0)),null,note+" refused child cannot publish old native path");
                eq(state(o,species.get(1),uuid(1)),null,note+" lost child source retires co-resident receipt");
                eq(o.loadedColumns(),holders,note+" original held cohort");
                stats.parentShellRefusals++;break turns;
            }
            for(int j=0;j<count;j++){
                String name=species.get(j);UUID who=uuid(j);var n=rows.get(at++);
                eq(n[0],"P",note+" body row");eq(Integer.parseInt(n[7]),j,note+" body slot");
                var lower=state(o,name,who);
                if(repath&&(profile==5||profile==7)&&startId==15&&t==39&&j==4){
                    eq(lower,null,note+" actual new route reaches original peer boundary");
                    var q=old[j].position();var nativeEnd=new Vec3(value(n[9]),value(n[10]),value(n[11]));
                    var shell=LiveItemEntities.dryCarryShell(body(name,q,true).sweep(nativeEnd.x()-q.x(),nativeEnd.y()-q.y(),nativeEnd.z()-q.z())).inflate(0,1,0);
                    eq(shell.intersects(body(species.get(2),view(o,2).position(),false)),true,note+" native approach reaches current adult pig shell");
                    eq(o.loadedColumns(),holders,note+" no new holder at withdrawal");
                    stats.repathWithdrawals++;break turns;
                }
                if(kinGeometry&&j==1){
                    eq(lower,null,note+" actual unsupported child Stroll path is still refused");
                    eq(Integer.parseInt(n[45]),15,note+" native selected seam target");
                    if(selected)eq(refusedStroll.get(),1,note+" actual source Stroll selection refused");
                    eq(o.loadedColumns(),holders,note+" original held columns");
                    stats.parentGeometryRefusals++;break turns;
                }
                if(lower==null)throw new AssertionError(note+" proved cohort body withdrew "+j);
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
                if(carry||activeKin){
                    var nav=lower.nav().view();
                    eq(nav.id(),Long.parseLong(n[39])==0?null:Long.valueOf(n[39]),note+" native retained path identity");
                    eq(nav.done(),Boolean.parseBoolean(n[40]),note+" native done");
                    eq(nav.countdown(),Integer.parseInt(n[41]),note+" native watchdog");
                    eq(Float.floatToRawIntBits(nav.waypoint()),fnum(n[42]),note+" native waypoint");
                    var end=new BlockPos(Integer.parseInt(n[43]),Integer.parseInt(n[44]),Integer.parseInt(n[45]));
                    eq(nav.target(),end.equals(new BlockPos(0,0,0))?null:end,note+" native navigation target");
                    int remain=Integer.parseInt(n[46]);eq(nav.remaining().size(),remain,note+" source remaining path");
                    for(int k=0;k<remain;k++){
                        int r=47+k*3;
                        eq(nav.remaining().get(k),new BlockPos(Integer.parseInt(n[r]),Integer.parseInt(n[r+1]),Integer.parseInt(n[r+2])),note+" source ordered node");
                        stats.nodes++;
                    }
                    if(repath){
                        eq(lower.nav().snapshotForTest(),n[47+remain*3],note+" native delayed/recompute lifetime");
                        if(waitingBefore[j]&&!lower.nav().waiting()&&lower.nav().lastRecompute()>lastBefore[j]){
                            stats.delayedRetries++;
                            var oldLife=beforeTurnLife[j];var currentLife=nav.lifetime();
                            if(oldLife.id()!=null){
                                eq(currentLife.aboutPath(oldLife.id()),oldLife.about(),note+" delayed released path cursor");
                                eq(currentLife.nodesOf(oldLife.id()),null,note+" delayed released identity has no full path");
                            }
                        }
                    }
                }
                var look=lower.look();eq(look!=null,Boolean.parseBoolean(n[35]),note+" native LookAround");
                if(look!=null){eq(look.time(),Integer.parseInt(n[36]),note+" look clock");
                    eq(raw(look.relX()),num(n[37]),note+" look x");eq(raw(look.relZ()),num(n[38]),note+" look z");}
                var parent=o.nativeFollowParent(who);
                if(activeKin){
                    int parentId=Integer.parseInt(n[n.length-3]);
                    if(j==childSlot){
                        if(parent==null)throw new AssertionError(note+" active child source lost");
                        eq(parent.parent(),parentId<0?null:uuid(parentId-id),note+" actual selected current adult kin");
                        eq(parent.recalc(),Integer.parseInt(n[n.length-2]),note+" actual native requery clock");
                        eq(parent.parent()!=null,Boolean.parseBoolean(n[n.length-1]),note+" native FollowingParent active");
                        eq(parent.requests(),requested,note+" native parent requests");
                        if(parentBeforeTurn!=null&&parentBeforeTurn.parent()!=null&&parent.parent()==null&&!parent.stroll().nav().done())stats.parentStops++;
                    }else{
                        eq(parent,null,note+" actual adult independent source");eq(parentId,-1,note+" no adult parent");
                    }
                }else if(parent!=null){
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
                if(!p.equals(q)){stats.motions++;if(activeKin&&j==adultSlot)stats.adultMoves++;}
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
        if(carry){
            for(var entry:changedCells.entrySet()){
                var cell=entry.getKey();int original=entry.getValue();
                if(level.block(cell).orElseThrow()!=original)eq(editor.replace(cell,original,2).isPresent(),true,"restore independent route fixture");
                var col=new ChunkPos(cell.x()>>4,cell.z()>>4);
                var cold=SavedChunkFeed.decodeStock(store.read(col).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS).world();
                eq(cold.block(cell.x()&15,cell.y(),cell.z()&15),original,"restore physical route terrain");
            }
        }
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
    private static void shapeControls(TicketedStockLevel level,StockAnimalStepOwnerTest.Store store,Path root)throws Exception{
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(initial(0,0),initial(0,1)),0,()->{});
        var o=owner(level,disk,new AtomicInteger(88),new RegionCounters.Seeds(1785L,0),true,
                new ArrayList<>(),new ArrayList<>(),false,null);
        for(int t=1;t<=4;t++)o.tick(List.of(COL),Map.of(COL,1L),t,2);
        var active=state(o,"pig",uuid(1));eq(active!=null&&!active.nav().done(),true,"real native retained pig route");
        var play=new LivePlayWorld(level,true,e->{});
        var physics=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320,play,false,false);
        var strict=physics.nativeGroundFollowFence(view(o,1).position());
        var neutral=active.fence();
        eq(strict.farmNeutral(),false,"generic navigation still strict");
        eq(neutral.farmNeutral(),true,"actual passive farm path carries neutral receipt");
        var registry=VanillaWorldRegistries.v26_4_1().blockStates();
        int grass=registry.decode(new StringTag("minecraft:grass_block")),dirt=registry.decode(new StringTag("minecraft:dirt"));
        var cell=new BlockPos(7,63,4);var chunk=level.editable(COL).orElseThrow().world();
        long general=chunk.blockVersion(),farm=chunk.stockFarmPathVersion();
        eq(play.replace(cell,dirt,2).isPresent(),true,"same-shape control edit");
        play.flush();
        eq(physics.nativeGroundFollowCurrent(neutral),true,"passive proof remains current");
        eq(physics.nativeGroundFollowCurrent(strict),false,"generic proof still retires");
        eq(play.replace(cell,grass,2).isPresent(),true,"restore grass");
        play.flush();
        eq(chunk.blockVersion(),general+2,"general version records both changes");
        eq(chunk.stockFarmPathVersion(),farm,"passive path does not require recompute");
        // Even a shape-changing edit restored before the next turn is
        // unproved: the native ordered dispatcher may have seen it.
        eq(play.replace(cell,0,2).isPresent(),true,"actual shape change");
        play.flush();eq(play.replace(cell,grass,2).isPresent(),true,"restore before resident turn");
        play.flush();
        eq(chunk.blockVersion(),general+4,"general monotone version");
        eq(chunk.stockFarmPathVersion(),general+4,"unproved shape edits remain visible after restoration");
        eq(physics.nativeGroundFollowCurrent(neutral),false,"never infer same shape from final bytes");
        eq(SavedChunkFeed.decodeStock(store.read(COL).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS)
                .world().block(7,63,4),grass,"actual restored terrain bytes");
        var held=o.loadedColumns();o.tick(List.of(COL),Map.of(COL,1L),5,2);o.flush(5,()->{});
        eq(state(o,"pig",uuid(1)),null,"actual retained path refuses unowned dispatch");
        o.tick(List.of(COL),Map.of(COL,1L),6,2);o.flush(6,()->{});
        eq(state(o,"pig",uuid(1)),null,"no restart of retired lifetime");eq(o.loadedColumns(),held,"same holders");
        o.unload(COL);eq(new ItemEntityAnvil(root).read(COL).entities().size(),2,"actual existing bodies retained");
    }

    private static void repathNowControls()throws Exception{
        var expected=new ArrayList<String>();
        try(var in=Objects.requireNonNull(StockFarmCohortOwnerTest.class.getResourceAsStream("stock-farm-repath-chunk-reads-source.tsv"))){
            expected.addAll(new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList());
        }
        for(int s=0;s<8;s++){
            var cache=new NativeResidentChunkReads();var held=new HashMap<Long,Long>();
            java.util.function.LongUnaryOperator current=k->held.getOrDefault(k,0L);
            var none=new ChunkPos(-1,0);var biome=new ChunkPos(0,-1);var loading=new ChunkPos(1,0);var center=new ChunkPos(0,0);
            held.put(biome.pack(),300L);
            var seed=new NativeResidentChunkReads.Plan(current,true);
            if(s%2==0){seed.peek(new BlockPos(-16,64,0));seed.biome(new BlockPos(0,64,-16));}
            if(s%3==0)seed.load(new BlockPos(16,64,0));
            eq(cache.accept(seed,current),true,"actual existing native cache inputs");
            if((s+2*0-1)%3!=0)held.put(none.pack(),200L);
            held.put(center.pack(),300L);
            if(s%2==0&&held.containsKey(none.pack())){
                eq(cache.canNowAfter(new NativeResidentChunkReads.Plan(current),current,none.pack()),false,"remembered NONE still refuses target");
            }
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++){
                boolean full=((x+2*z+s%4)%3!=0&&x!=2)||(x==0&&(z==0||z==-1));
                long k=new ChunkPos(x,z).pack();
                if(full)held.putIfAbsent(k,400L+16L*(x+2)+z+2);
                else held.remove(k);
            }
            var plan=new NativeResidentChunkReads.Plan(current);
            var prior=cache.heldSlots();var pending=cache.pendingRows();
            eq(cache.canNowAfter(plan,current,center.pack()),true,"project actual target getChunkNow");
            eq(cache.heldSlots(),prior,"projection does not alter live cache");
            plan.now(0,0);
            for(int x=-2;x<=2;x++)for(int z=-2;z<=2;z++)plan.now(x,z);
            eq(cache.accept(plan,current),true,"native ordered path region");
            eq(cache.pendingRows(),pending,"getChunkNow adds no UNKNOWN");
            StringBuilder out=new StringBuilder("R ").append(s);
            var slots=cache.heldSlots();
            for(int i=0;i<4;i++){
                if(i==slots.size()){while(i++<4)out.append(" -");break;}
                var row=slots.get(i);out.append(' ').append(row.key()).append(':').append(row.status()).append(':').append(row.held());
            }
            out.append(' ').append(cache.pendingRows().size());
            for(var row:cache.pendingRows())out.append(' ').append(row.key()).append(':').append(row.level());
            eq(out.toString(),expected.get(s),"actual ChunkReads source region row");
            var stale=new NativeResidentChunkReads.Plan(current);stale.now(2,2);
            held.put(new ChunkPos(2,2).pack(),999L);var before=cache.heldSlots();
            eq(cache.accept(stale,current),false,"absent getChunkNow holder changed before acceptance");eq(cache.heldSlots(),before,"stale plan no cache change");
            var mixed=new NativeResidentChunkReads.Plan(current);mixed.now(2,1);mixed.load(new BlockPos(32,64,16));
            eq(cache.accept(mixed,current),false,"now absence cannot permit ordinary missing load");
        }
        System.out.println("8 exact actual native getChunkNow region cache rows, stale/remembered NONE/no new UNKNOWN controls");
    }
    private static void repathControls(TicketedStockLevel level,StockAnimalStepOwnerTest.Store store,Path root,java.util.concurrent.atomic.AtomicLong clock)throws Exception{
        for(boolean prepared:new boolean[]{false,true}){
            var disk=new ItemEntityAnvil(root.resolve(""+prepared));disk.initializeIfAbsent(COL,List.of(initial(0,0),initial(0,1)),0,()->{});
            var o=owner(level,disk,new AtomicInteger(88),new RegionCounters.Seeds(1785L,0),true,new ArrayList<>(),new ArrayList<>(),false,null);
            for(int t=1;t<=4;t++){clock.set(t);o.tick(List.of(COL),Map.of(COL,1L),t,2);}
            var before=state(o,"pig",uuid(1));eq(before!=null&&!before.nav().done(),true,"actual active route");
            var cell=prepared?new BlockPos(7,64,4):new BlockPos(16,64,8);
            var col=new ChunkPos(cell.x()>>4,cell.z()>>4);
            var editor=new LivePlayWorld(level,true,e->{});editor.bindPassiveFarmShapes(o::passiveFarmShapeChanged);
            var held=o.loadedColumns();var listing=Map.of(COL,1L);var active=List.of(COL);
            clock.set(5);var cut=prepared?o.prepareResidents(active,listing):null;
            int stone=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
            eq(editor.directStockReplace(cell,0,stone,null,true),true,"existing strict edit still commits");
            eq(state(o,"pig",uuid(1)).nav().snapshotForTest(),before.nav().snapshotForTest(),"no active/cross-holder notification");
            if(cut!=null)eq(o.tickPrepared(cut,active,listing,5,2),true,"existing prepared turn runs");
            else o.tick(active,listing,5,2);
            eq(state(o,"pig",uuid(1)),null,"original unsupported path withdrawal");
            eq(o.loadedColumns(),held,"no new owner or holder");
            eq(SavedChunkFeed.decodeStock(store.read(col).orElseThrow(),StockAnimalStepOwnerTest.BOUNDS)
                    .world().block(cell.x()&15,cell.y(),cell.z()&15),stone,"physical existing edit");
            eq(editor.directStockReplace(cell,stone,0,null,true),true,"restore test terrain");
            o.flush(5,()->{});o.unload(COL);eq(disk.read(COL).entities().size(),2,"actual original bodies retained");
        }
    }
    public static void main(String...args)throws Exception{
        var cases=new LinkedHashMap<String,List<String[]>>();
        boolean mixed=args.length>0&&(args[0].equals("mixed-age")||args[0].matches("[4-9]/.*"));
        boolean activeKin=args.length>0&&args[0].equals("active-kin");
        boolean repath=args.length>0&&args[0].equals("repath");
        boolean carry=args.length>0&&args[0].equals("shape-carry");
        String source=activeKin?"stock-farm-active-kin-source.tsv":repath?"stock-farm-repath-source.tsv":carry?"stock-farm-shape-carry-source.tsv":mixed?"stock-farm-mixed-cohort-source.tsv":"stock-farm-cohort-source.tsv";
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
            var clock=new java.util.concurrent.atomic.AtomicLong();
            try(var level=repath?new TicketedStockLevel(4,1,store,at->{throw new AssertionError("unrequested generation");},
                    new StockAnimalStepOwnerTest.Immediate(),true,StockAnimalStepOwnerTest.TICKS,clock::get,StockAnimalStepOwnerTest.BOUNDS)
                    :TicketedStockReadinessTest.level(store);var hold=level.holdSpawn(COL)){
                level.settleBetweenTicks();
                for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++){var c=new ChunkPos(x,z);level.startWork(c,true);level.startWork(c,false);}
                level.settleBetweenTicks();
                for(var e:cases.entrySet()){
                    if(args.length>0&&!args[0].equals("mixed-age")&&!carry&&!repath&&!activeKin&&!e.getKey().startsWith(args[0]))continue;
                    if((carry||repath||activeKin)&&args.length>1&&!e.getKey().startsWith(args[1]))continue;
                    for(boolean selected:new boolean[]{false,true})run(level,store,root.resolve(e.getKey().replace('/','-')+"-"+selected),e.getValue(),selected,stats,repath,clock);
                }
                if(args.length==0)guardControls(level,root.resolve("guard-controls"));
                if(carry&&args.length==1)shapeControls(level,store,root.resolve("shape-controls"));
                if(repath&&args.length==1){repathControls(level,store,root.resolve("repath-controls"),clock);repathNowControls();}
                if(args.length>0&&args[0].equals("mixed-age")){
                    // Multiple historical young same-species source
                    // streams still lack the current active-kin owner.
                    var first=new LinkedHashMap<>(initial(10,0).children());first.put("Pos",vec(new Vec3(3.5,64,3.5)));
                    var second=new LinkedHashMap<>(first);second.put("UUID",LiveItemEntities.uuidTag(uuid(1)));
                    second.put("Pos",vec(new Vec3(12.5,64,3.5)));
                    var third=new LinkedHashMap<>(initial(10,1).children());third.put("UUID",LiveItemEntities.uuidTag(uuid(2)));
                    third.put("Pos",vec(new Vec3(8.5,64,12.5)));
                    var disk=new ItemEntityAnvil(root.resolve("multiple-active-young-kin"));
                    disk.initializeIfAbsent(COL,List.of(new CompoundTag(first),new CompoundTag(second),new CompoundTag(third)),0,()->{});
                    var o=owner(level,disk,new AtomicInteger(0),new RegionCounters.Seeds(1785L,0),true,
                            new ArrayList<>(),new ArrayList<>(),false,null);var held=o.loadedColumns();
                    o.tick(List.of(COL),Map.of(COL,1L),1,2);o.flush(1,()->{});
                    for(int j=0;j<3;j++)eq(state(o,"cow",uuid(j)),null,"multiple historical young remain outside active kin cut");
                    eq(disk.read(COL).entities().size(),3,"actual originally admitted kin retained");eq(o.loadedColumns(),held,"kin holder fence");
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
        if(activeKin){
            if(args.length==1){
                eq(cases.size(),16,"actual native active parent trajectories");
                eq(stats.frames,2596,"accepted native physical body frames");eq(stats.orderCuts,648,"actual read-entry orders");
                eq(stats.cold,44,"actual cold cohort reopens");eq(stats.nodes,6698,"ordered native path nodes");
                eq(stats.parentRequests,150,"actual native FollowParent requery requests");
                eq(stats.parentMoves,84,"changed actual adult positions");eq(stats.parentRetargets,48,"actual resolved target changes");
                eq(stats.adultMoves,806,"actual adult movement frames");eq(stats.parentEarlier,60,"parent earlier in current turn");eq(stats.parentLater,90,"parent later in current turn");
                eq(stats.parentStops,2,"retained path after actual FollowParent STOP");
                eq(stats.parentGeometryRefusals,4,"actual seam selection refusals");eq(stats.parentShellRefusals,2,"actual original peer-shell refusal");
            }
            System.out.println("active parent requests "+stats.parentRequests+", moving target changes "+stats.parentMoves+", retargeted cells "+stats.parentRetargets+", adult moves "+stats.adultMoves+", earlier/later targets "+stats.parentEarlier+"/"+stats.parentLater+", retained paths after STOP "+stats.parentStops+", geometry/shell refusals "+stats.parentGeometryRefusals+"/"+stats.parentShellRefusals+", ordered nodes "+stats.nodes);
        }
        if(repath){
            if(args.length==1){
                eq(cases.size(),7,"native shape-recompute routes");eq(stats.frames,2816,"complete accepted physical frames");
                eq(stats.orderCuts,378,"native observed body read order");eq(stats.cold,20,"physical cold cohorts");
                eq(stats.edits,28,"actual strict shape edits");eq(stats.pathHits,20,"native sphere hits");
                eq(Arrays.toString(stats.hitsBySpecies),"[4, 4, 2, 4, 6]","all five current farm species");
                eq(stats.nodes,1970,"retained ordered nodes");eq(stats.repathWithdrawals,4,"actual new route shell withdrawals");
                eq(stats.immediateRepaths,8,"native immediate reseach");eq(stats.detours,4,"native ordered detours");
                eq(stats.delayedQueued,12,"native >= cooldown wait cuts");eq(stats.delayedRetries,10,"native delayed retry");
            }
            System.out.println("strict shape edits "+stats.edits+", native sphere hits "+stats.pathHits+" "+Arrays.toString(stats.hitsBySpecies)+", retained nodes "+stats.nodes+", actual repath shell withdrawals "+stats.repathWithdrawals+
                    ", immediate "+stats.immediateRepaths+", detours "+stats.detours+", queued "+stats.delayedQueued+", retries "+stats.delayedRetries);
        }
        if(carry){
            if(args.length==1){
                eq(cases.size(),9,"native same-shape positive/negative cuts");
                eq(stats.frames,4440,"complete native physical body frames");
                eq(stats.orderCuts,540,"actual native body read order");
                eq(stats.cold,28,"cold physical cohorts");
                eq(stats.edits,288,"actual material-only edits");
                eq(stats.pathHits,266,"native changed cell inside retained path sphere");
                eq(Arrays.toString(stats.hitsBySpecies),"[18, 52, 38, 84, 74]","active retained paths in all five species");
                eq(stats.nodes,1844,"actual ordered retained node records");
            }
            System.out.println("stock farm same-shape route edits "+stats.edits+", actual native recompute sphere hits "+stats.pathHits+" "+Arrays.toString(stats.hitsBySpecies)+", retained ordered nodes "+stats.nodes);
        }
        System.out.println("stock farm cohort "+stats.frames+" physical body frames "+Arrays.toString(stats.bySpecies)+", "+stats.orderCuts+" observed ordered cuts, "+
                stats.cold+" cold cohort reopens, "+stats.motions+" moves, "+stats.steps+" steps, "+stats.starts+" EatBlock starts, "+stats.meals+" meals, "+stats.sounds+
                " sounds; "+stats.concurrentSounds+" multiple-sound and "+stats.concurrentEvents+" multiple-event turns; "+stats.withdrawals+" actual peer-shell withdrawals, "+stats.grown+" natural growth cuts, "+stats.young+" still-young frames, "+stats.growthGuards+" actual growth-boundary refusals");
        if(args.length==0){main("mixed-age");main("shape-carry");main("repath");main("active-kin");}
    }
}

// Keep the observer proxy in the runtime package for package-private source receipts.
interface FarmReadWitnessMarker {}
