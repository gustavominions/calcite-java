package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Source Entities.tick_next and native canFloat Stroll paths on
 * real stock pool/stone-bank columns with matching physical lighting. */
public final class StockFarmFloatPathOwnerTest {
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final UUID ID=new UUID(3171,80);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static final List<String> SPECIES=List.of("cow","mooshroom","pig");
    private static final List<ChunkPos> ALL=new ArrayList<>();
    static {for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)ALL.add(new ChunkPos(x,z));}
    private record Cut(int kind,int first,long seed,int cold,int scenario,boolean noGravity){}
    private record Expected(String[] p,String[] s){}
    private static void eq(Object have,Object want,String why){if(!Objects.equals(have,want))throw new AssertionError(why+": "+have+" != "+want);}
    private static long bits(double d){return Double.doubleToRawLongBits(d);}
    private static long bits(float f){return Integer.toUnsignedLong(Float.floatToRawIntBits(f));}
    private static long n(String[] r,int i){return Long.parseUnsignedLong(r[i]);}
    private static boolean b(String[] r,int i){return Boolean.parseBoolean(r[i]);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Object field(Object o,String name)throws Exception{var f=o.getClass().getDeclaredField(name);f.setAccessible(true);return f.get(o);}
    private static Object mob(LiveItemEntities o)throws Exception{return ((Map<?,?>)field(field(o,"mobs"),"mobs")).get(ID);}
    private static StockFloatGoal.State state(LiveItemEntities o)throws Exception{
        var m=mob(o);var floating=(StockFloatGoal.State)field(m,"floatGoal");
        if(floating!=null)return floating;
        var dry=(StockPigStroll.State)field(m,"pigStroll");
        if(dry==null)return null;
        // Test projection of already transferred real source clocks.
        return new StockFloatGoal.State(dry.voice().random(),false,dry.voice().quiet(),dry.look(),
                new StockFloatGoal.Navigation(dry.nav(),dry.fence(),dry.running(),dry.target(),(StockGroundMotion.Jump)field(m,"farmStrollJump")));
    }
    private static CompoundTag row(Cut cut){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+SPECIES.get(cut.kind)));f.put("UUID",LiveItemEntities.uuidTag(ID));
        f.put("Pos",vec(new Vec3(8.5,64.4+cut.scenario,8.5)));f.put("Motion",vec(new Vec3(0,0,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(10));f.put("NoGravity",new ByteTag((byte)(cut.noGravity?1:0)));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));f.put("Age",new IntTag(0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(4));
        if(cut.kind==1)f.put("Type",new StringTag("brown"));
        return new CompoundTag(f);
    }
    private static StockAnimalStepOwnerTest.Store terrain(Path path,int scenario)throws Exception{
        var store=new StockAnimalStepOwnerTest.Store(path,false,false);
        int stone=REG.blockStates().decode(new StringTag("minecraft:stone")),water=REG.blockStates().decode(new StringTag("minecraft:water"));
        for(var p:ALL){
            var doc=ChunkNbtDocument.createFull(p,-4);
            var floor=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),stone);
            var fluids=new RuntimePalette(RuntimePalette.Kind.BLOCK_STATES,REG.blockStates().size(),0);
            for(int x=0;x<16;x++)for(int z=0;z<16;z++){
                int gx=(p.x()<<4)+x;
                int cell=gx>=11?(scenario>0?stone:0):water;
                for(int y=0;y<=scenario;y++)fluids.set(x,y,z,cell);
            }
            doc=doc.withSection(ChunkSectionNbt.create(3).withPalette(floor.kind(),REG.blockStates(),floor).withLight(true,new NibbleLayer(0)).withLight(false,new NibbleLayer(0)))
                    .withSection(ChunkSectionNbt.create(4).withPalette(fluids.kind(),REG.blockStates(),fluids).withLight(true,new NibbleLayer(0)).withLight(false,new NibbleLayer(0)));
            var fields=new LinkedHashMap<>(doc.tag().children());fields.put("isLightOn",new ByteTag((byte)1));
            store.write(doc.withTag(new CompoundTag(fields)));
        }
        return store;
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,Cut cut,int id,List<ResidentIdleAmbient.Sound> sounds,List<LiveItemPhysics.GroundLanding> events,List<ChunkPos> columns)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError("item drop");}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected fluid event");}
            public void sound(BlockPos p,String key){throw new AssertionError("unexpected fluid sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain change");}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(events::add);
        var owner=new LiveItemEntities(physics,disk,new AtomicInteger(id-1)::incrementAndGet,UUID::randomUUID);
        owner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(cut.seed,0),0));
        owner.bindResidentIdleAmbient(sounds::add);
        for(var p:columns)owner.activate(p);
        return owner;
    }
    private static void reads(TicketedStockLevel level,String[] p,String why){
        var slots=new ArrayList<String>();
        for(int i=46;i<50;i++)if(!p[i].endsWith(":-1:0"))slots.add(p[i]);
        eq(level.residentReadHeldSlots().stream().map(x->x.key()+":"+x.status()+":"+x.held()).toList(),slots,why+" native four FULL slots");
        var pending=List.of(Arrays.copyOfRange(p,51,p.length));eq(pending.size(),Integer.parseInt(p[50]),"reference count");
        eq(level.pendingResidentReadRows().stream().map(x->x.key()+":"+x.level()).toList(),pending,why+" native UNKNOWN order");
    }
    private static int stop(Cut cut){
        if(cut.seed==686)return cut.noGravity?99:11;
        if(cut.seed==5219)return 5;
        return 161;
    }
    private static double positiveZero(double v){return v==0?0:v;}
    private static int[] route(Path path,StockAnimalStepOwnerTest.Store store,Cut cut,List<Expected> rows,boolean remoteEdit)throws Exception{
        var readBefore=new TreeMap<Long,byte[]>();
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(cut)),0,()->{});
        int turns=0,wet=0,dry=0,splash=0,swim=0,breaths=0,current=0,refill=0,cold=0,refused=0,pathFrames=0,pathStarts=0,strolling=0,wetPath=0,dryPath=0,aboutFrames=0,advances=0,jumpOut=0,signedZero=0,grounded=0,landings=0,steps=0,releases=0,handoffs=0,handedFrames=0,edits=0;
        var sounds=new ArrayList<ResidentIdleAmbient.Sound>();var events=new ArrayList<LiveItemPhysics.GroundLanding>();
        var clock=new java.util.concurrent.atomic.AtomicLong();
        try(var level=new TicketedStockLevel(4,1,store,p->{throw new AssertionError("generation");},new StockAnimalStepOwnerTest.Immediate(),true,TICKS,clock::get,BOUNDS);var hold=level.holdSpawn(C)){
            level.restoreTickets(ALL.stream().map(p->new TicketSavedData.Restored(p,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
            for(var p:ALL)StockLocalBlockCommandOwnerTest.load(level,p);
            level.promoteWaitingBodies();level.settleBetweenTicks();for(var p:ALL)readBefore.put(p.pack(),store.read(p).orElseThrow().bytes());
            var owner=open(level,disk,cut,cut.first,sounds,events,ALL);var held=owner.loadedColumns();
            eq(held.size(),9,"already held physical bodies");eq(owner.mobViews().size(),1,"existing admitted resident");
            int oldAir=300,lastCursor=0;long lastPath=-1;boolean oldGround=false,handed=false;double oldFall=0;
            for(var expected:rows){
                var p=expected.p;int t=Integer.parseInt(p[7]);String why=cut+" turn "+t;
                if(state(owner)==null)throw new AssertionError(why+" no Float initial state");
                clock.set(t);level.clearResidentReadSlots();sounds.clear();events.clear();owner.tick(List.of(C),t,2);
                var v=owner.mobViews().getFirst();var s=state(owner);
                if(s==null){
                    eq(t,stop(cut),why+" exact unchanged scope boundary");
                    eq(b(p,18),false,why+" strict source cache seam, not a grounded withdrawal");
                    eq(b(p,28),true,why+" actual native Stroll retained/starting");
                    eq(owner.nativeGroundEntityPath(ID),null,why+" retired path publication");
                    eq(cold,1,why+" last exact physical endpoint cold");
                    owner.flush(t,()->{});eq(disk.read(C).entities().size(),1,why+" retained ordinary entity");
                    refused++;break;
                }
                if(t==stop(cut))throw new AssertionError(why+" escaped strict boundary");
                if(field(mob(owner),"pigStroll")!=null){
                    handedFrames++;
                    if(!handed){handed=true;handoffs++;
                        var dryOwner=(StockPigStroll.State)field(mob(owner),"pigStroll");
                        eq(dryOwner.fence()!=null&&dryOwner.fence().farmNeutral(),true,why+" handoff actual passive edit fence");
                        eq(field(mob(owner),"floatGoal"),null,why+" original stream transferred rather than duplicated");
                        System.out.println("HANDOFF "+why+" native cursor="+p[39]);
                    }
                }else if(handed)throw new AssertionError(why+" dry source not retained");
                eq(v.entity(),Integer.parseInt(p[8]),why+" actual id");eq(v.uuid(),ID,why+" uuid");
                long[] actual={bits(v.position().x()),bits(v.position().y()),bits(v.position().z()),bits(v.velocity().x()),bits(v.velocity().y()),bits(v.velocity().z()),bits(v.yaw()),bits(v.pitch()),bits(v.headYaw())};
                for(int i=0;i<actual.length;i++)eq(actual[i],n(p,9+i),why+" body field "+i);
                eq(v.ground(),b(p,18),why+" ground");if(v.ground())grounded++;
                boolean landed=v.ground()&&!oldGround&&oldFall>0;
                if(landed)landings++;
                oldGround=v.ground();oldFall=Double.longBitsToDouble(n(p,19));eq(s.random().seed(),n(p,20),why+" native complete draw stream");
                eq(field(mob(owner),"noAction"),Integer.parseInt(p[21]),why+" noAction");
                eq(s.running(),b(p,22),why+" Float running");
                eq(s.ambientTime(),Integer.parseInt(p[23]),why+" ambient time");
                eq(s.look()!=null,b(p,24),why+" LookAround running");
                if(s.look()!=null){eq(s.look().time(),Integer.parseInt(p[25]),why+" look time");eq(bits(s.look().relX()),n(p,26),why+" look x");eq(bits(s.look().relZ()),n(p,27),why+" look z");}
                var nav=s.navigation();
                eq(nav!=null&&nav.strolling(),b(p,28),why+" native Stroll active");
                if(b(p,28))strolling++;
                var lifetime=nav==null?null:nav.follow().view();
                eq(lifetime==null?0L:lifetime.made(),Long.parseLong(p[29]),why+" native paths made");
                eq(lifetime==null||lifetime.id()==null?-1L:lifetime.id(),Long.parseLong(p[37]),why+" native path id");
                eq(lifetime==null?0:lifetime.lifetime().nodes(),Integer.parseInt(p[38]),why+" native path nodes");
                eq(lifetime==null?0:lifetime.next(),Integer.parseInt(p[39]),why+" native cursor");
                if(nav!=null){
                    var goal=nav.target();
                    eq(bits(goal.x()+.5),n(p,34),why+" target x");eq(bits((double)goal.y()),n(p,35),why+" target y");eq(bits(goal.z()+.5),n(p,36),why+" target z");
                }
                if(lifetime!=null&&lifetime.id()==null&&lastPath>=0){releases++;lastPath=-1;
                    eq(owner.nativeGroundEntityPath(ID),List.of(),why+" source completed/cleared real path");
                }
                if(lifetime!=null&&lifetime.id()!=null){
                    pathFrames++;
                    if(lifetime.id()!=lastPath){pathStarts++;lastPath=lifetime.id();}
                    else if(lifetime.next()!=lastCursor)advances++;
                    lastCursor=lifetime.next();
                    if(bits(v.velocity().y())==bits((double).3F))jumpOut++;
                    if(bits(v.velocity().x())==bits(-0.0)||bits(v.velocity().z())==bits(-0.0))signedZero++;
                    if(Double.longBitsToDouble(n(p,30))>0)wetPath++;else dryPath++;
                    var pair=lifetime.lifetime().about();
                    if(pair!=null){
                        eq(pair.previous(),new BlockPos(Integer.parseInt(p[40]),Integer.parseInt(p[41]),Integer.parseInt(p[42])),why+" previous node");
                        eq(pair.next(),new BlockPos(Integer.parseInt(p[43]),Integer.parseInt(p[44]),Integer.parseInt(p[45])),why+" next node");aboutFrames++;
                    }else for(int z=40;z<=45;z++)eq(p[z],"0",why+" no pair");
                    eq(owner.nativeGroundEntityPath(ID),lifetime.remaining(),why+" published retained path");
                }
                boolean sourceWet=Double.longBitsToDouble(n(p,30))>0;
                eq(field(mob(owner),"floatWet"),sourceWet,why+" actual base wet latch");
                if(sourceWet)wet++;else dry++;
                eq(v.air(),Integer.parseInt(p[31]),why+" living air");if(v.air()<oldAir)breaths++;if(v.air()>oldAir)refill++;oldAir=v.air();
                eq(bits(v.health()),n(p,32),why+" no damage");if(v.velocity().x()!=0||v.velocity().z()!=0)current++;
                eq(bits((Float)field(field(mob(owner),"look"),"body")),n(p,33),why+" body rotation");
                reads(level,p,why);eq(owner.loadedColumns(),held,why+" no new holder or admission");
                var sr=expected.s;eq(sounds.size(),Integer.parseInt(sr[1]),why+" actual ordered sounds");
                var expectedPosts=new ArrayList<String>();
                for(int i=0;i<sounds.size();i++){var sound=sounds.get(i);int at=2+i*6;
                    eq(sound.kind().name(),"minecraft:"+sr[at],why+" sound id");eq(bits(sound.kind().volume()),n(sr,at+1),why+" volume");
                    eq(bits(sound.pitch()),n(sr,at+2),why+" pitch");eq(bits(sound.at().x()),n(sr,at+3),why+" sound x");
                    eq(bits(sound.at().y()),n(sr,at+4),why+" sound y");eq(bits(sound.at().z()),n(sr,at+5),why+" sound z");
                    if(sound.kind().name().endsWith(".splash")){splash++;expectedPosts.add("minecraft:splash");}
                    if(sound.kind().name().endsWith(".swim")){swim++;expectedPosts.add("minecraft:swim");}
                    if(sound.kind().name().endsWith(".step")){steps++;expectedPosts.add("minecraft:step");}
                }
                if(landed)expectedPosts.add("minecraft:hit_ground");
                eq(events.stream().map(LiveItemPhysics.GroundLanding::event).toList(),expectedPosts,why+" source movement posts");
                owner.flush(t,()->{});var f=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
                eq(f.get("Pos"),vec(v.position()),why+" physical Anvil pose");eq(f.get("Motion"),vec(v.velocity()),why+" physical Anvil velocity");
                eq(f.get("fall_distance"),new DoubleTag(Double.longBitsToDouble(n(p,19))),why+" physical fall");
                eq(f.get("Air"),new ShortTag(Short.parseShort(p[31])),why+" physical air");
                eq(f.containsKey("floatGoal"),false,why+" transient selector not serialized");turns++;
                if(remoteEdit&&handed&&edits==0){
                    // The transferred actual path has one remaining node
                    // and still owns the current source cursor. This
                    // direct ordinary air->stone edit is outside its
                    // native recompute sphere and outside the body shell.
                    // Existing dry path dispatcher must retain the real
                    // identity while rebinding only the changed holder.
                    var before=(StockPigStroll.State)field(mob(owner),"pigStroll");
                    var cell=new BlockPos(15,(int)v.position().y(),14);
                    eq(before.nav().nearChangedBlock(v.position(),cell),false,why+" native edit outside source sphere");
                    int stone=REG.blockStates().decode(new StringTag("minecraft:stone"));
                    var changedChunk=level.editable(C).orElseThrow().world();
                    long blockVersion=changedChunk.blockVersion();
                    var eventsBefore=level.pendingResidentReadRows();
                    var editor=new LivePlayWorld(level,true,e->{});editor.bindPassiveFarmShapes(owner::passiveFarmShapeChanged);
                    eq(editor.directStockReplace(cell,0,stone,null,true),true,why+" actual direct shape edit");
                    editor.flush();
                    eq(changedChunk.blockVersion(),blockVersion+1,why+" physical shape version");
                    var after=(StockPigStroll.State)field(mob(owner),"pigStroll");
                    eq(after.nav().snapshotForTest(),before.nav().snapshotForTest(),why+" source outside-sphere path unchanged");
                    eq(after.nav().lifetime(),before.nav().lifetime(),why+" actual same native path ID/cursor");
                    eq(after.fence().farmNeutral(),true,why+" actual passive shape fence");
                    var holder=after.fence().columns().stream().filter(c->c.pos().equals(C)).findFirst().orElseThrow();
                    eq(holder.version(),changedChunk.stockFarmPathVersion(),why+" changed actual holder rebound");
                    if(Objects.equals(after.fence(),before.fence()))throw new AssertionError(why+" edit did not rebind old path fence");
                    eq(level.pendingResidentReadRows(),eventsBefore,why+" no speculative recompute loads");
                    eq(SavedChunkFeed.decodeStock(store.read(C).orElseThrow(),BOUNDS).world().block(cell.x(),cell.y(),cell.z()),stone,why+" physical edit");
                    eq(owner.loadedColumns(),held,why+" no new entity holders");edits++;
                }
                if(t==stop(cut)-1){
                    // Fresh physical reader and constructor on exactly the
                    // accepted region bytes. No recreated body state,
                    // no guessed retained transient path on cold loading.
                    var copy=Files.createDirectories(path.resolveSibling(path.getFileName()+"-cold"));
                    Path original=path.resolve("r.0.0.mca"),target=copy.resolve("r.0.0.mca");
                    Files.copy(original,target);eq(Files.mismatch(original,target),-1L,why+" exact cold Anvil bytes");
                    var coldDisk=new ItemEntityAnvil(copy);eq(coldDisk.read(C).entities().getFirst().children(),f,why+" cold physical root");
                    var reloaded=open(level,coldDisk,cut,cut.first+1,new ArrayList<>(),new ArrayList<>(),ALL);
                    var body=reloaded.mobViews().getFirst();
                    eq(body.uuid(),ID,why+" cold physical uuid");eq(body.position(),v.position(),why+" cold pose");
                    eq(body.velocity(),new Vec3(positiveZero(v.velocity().x()),positiveZero(v.velocity().y()),positiveZero(v.velocity().z())),why+" cold motion");
                    eq(body.air(),v.air(),why+" cold air");eq(body.ground(),v.ground(),why+" cold ground");
                    eq(bits((Double)field(mob(reloaded),"fallDistance")),n(p,19),why+" cold fall");reloaded.unload(C);cold++;
                }
            }
            owner.unload(C);
            if(!remoteEdit)for(var at:ALL)eq(Arrays.equals(store.read(at).orElseThrow().bytes(),readBefore.get(at.pack())),true,"unchanged physical terrain "+at);
            else eq(edits,1,"transferred path real direct shape edit");
        }
        return new int[]{turns,wet,dry,splash,swim,breaths,current,refill,cold,refused,pathFrames,pathStarts,strolling,wetPath,dryPath,aboutFrames,advances,jumpOut,signedZero,grounded,landings,steps,releases,handoffs,handedFrames,edits};
    }
    public static void main(String[] args)throws Exception{
        var rows=new LinkedHashMap<Cut,List<Expected>>();
        try(var in=Objects.requireNonNull(StockFarmFloatPathOwnerTest.class.getResourceAsStream("stock-farm-float-path-source.tsv.gz"));
            var gzip=new java.util.zip.GZIPInputStream(in)){
            byte[] raw=gzip.readAllBytes();
            eq(java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(raw)),
                    "3d4f0ab64d7f5a1ae26c1e8855d0057d3c9c176871ed4f6f682514fc143eeb77","native raw witness SHA");
            var lines=new String(raw,java.nio.charset.StandardCharsets.US_ASCII).lines().toList();
            for(int i=0;i<lines.size();i+=2){var p=lines.get(i).split(" ");var s=lines.get(i+1).split(" ");
                var k=new Cut(Integer.parseInt(p[1]),Integer.parseInt(p[2]),Long.parseLong(p[3]),Integer.parseInt(p[4]),Integer.parseInt(p[5]),b(p,6));
                rows.computeIfAbsent(k,x->new ArrayList<>()).add(new Expected(p,s));
            }
        }
        int[] totals=new int[26],editedTotals=new int[26];var temp=Files.createTempDirectory("stock-farm-fluid");
        try{
            for(var e:rows.entrySet()){
                var root=Files.createTempDirectory(temp,"cut");
                try{
                    var counts=route(root.resolve("entities"),terrain(root.resolve("region"),e.getKey().scenario),e.getKey(),e.getValue(),false);
                    for(int i=0;i<counts.length;i++)totals[i]+=counts[i];
                    System.out.println(e.getKey()+" "+Arrays.toString(counts));
                    if(e.getKey().kind==2&&e.getKey().seed==13&&!e.getKey().noGravity&&e.getKey().scenario>0){
                        var changed=route(root.resolve("edited-entities"),terrain(root.resolve("edited-region"),e.getKey().scenario),e.getKey(),e.getValue(),true);
                        for(int i=0;i<changed.length;i++)editedTotals[i]+=changed[i];
                    }
                }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
            }
        }finally{Files.deleteIfExists(temp);}
        eq(rows.size(),72,"native complete routes");
        eq(Arrays.toString(totals),Arrays.toString(new int[]{6804,4524,2280,0,18,0,2858,0,72,36,2852,18,2852,2742,110,2848,49,4,172,103,3,6,2,2,42,0}),"exact accepted inventory");
        eq(editedTotals[0],320,"source-identical independent off-sphere edit routes");
        eq(editedTotals[23],2,"actual edited dry transfers");
        eq(editedTotals[25],2,"actual same-path fence rebinds");
        System.out.println("two actual direct off-sphere edit routes, full native unedited source-equivalent comparisons "+Arrays.toString(editedTotals));
        System.out.println("farm Float exact turns/wet/dry/splash/swim/breaths/current/refill/cold/refusals/path frames/starts/strolling/wet path/dry path/about/advances/bank jumps/signed zero/grounded/landings/steps/releases/handoffs/handed frames/edits: "+Arrays.toString(totals));
    }
}
