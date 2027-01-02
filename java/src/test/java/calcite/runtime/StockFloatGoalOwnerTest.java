package calcite.runtime;

import calcite.config.OrderedProperties;
import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;

/** Real saved ordinary active body goal/float and physical still-water owner.
 * Continuation across shallow partial ticks and true cold constructor reset. */
public final class StockFloatGoalOwnerTest {
    private static final String DIM="minecraft:overworld";
    private static final UUID ID=new UUID(1785,622);
    private static final ChunkPos C=new ChunkPos(0,0);
    private static final SavedChunkTicks TICKS=SavedChunkTicks.stockOwner();
    private static final SavedChunkFeed.Dimension BOUNDS=new SavedChunkFeed.Dimension(-64,24,true);
    private static final Map<String,String[]> NATIVE=new HashMap<>(),NATIVE_LOOK=new HashMap<>();
    private static final class Immediate extends AbstractExecutorService{
        public void execute(Runnable r){r.run();}
        public void shutdown(){}
        public List<Runnable> shutdownNow(){return List.of();}
        public boolean isShutdown(){return false;}
        public boolean isTerminated(){return false;}
        public boolean awaitTermination(long t,TimeUnit u){return false;}
    }
    private static void eq(Object a,Object b,String why){if(!Objects.equals(a,b))throw new AssertionError(why+": "+a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static CompoundTag row(String species,int scenario,boolean noGravity,String negative){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+species));
        f.put("UUID",LiveItemEntities.uuidTag(ID));
        double y=switch(scenario){case 0->64.4;case 1->64.3;case 2->64.55;case 4->64.7;case 5->64.48;default->64.41;};
        double vy=switch(scenario){case 0->.06;case 1->0;case 2->-.025;case 4,5->0;default->.04;};
        f.put("Pos",vec(new Vec3(8.5,negative.equals("eyes")?64:y,8.5)));
        f.put("Motion",vec(new Vec3(negative.equals("horizontal")?.1:0,vy,0)));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("Health",new FloatTag(species.equals("sheep")?8:10));f.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        f.put("PersistenceRequired",new ByteTag((byte)1));f.put("OnGround",new ByteTag((byte)0));f.put("Age",new IntTag(0));
        f.put("Fire",new ShortTag((short)0));f.put("Air",new ShortTag((short)300));f.put("fall_distance",new DoubleTag(4));
        if(negative.equals("noai"))f.put("NoAI",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static byte[] raw(Path folder,ChunkPos at)throws Exception{
        try(var region=AnvilRegionFile.openReadOnly(folder,at.regionX(),at.regionZ())){return region.read(at).orElseThrow();}
    }
    private static LiveItemEntities open(TicketedStockLevel level,ItemEntityAnvil disk,List<ChunkPos> all,long base)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("terrain change");});
        var fluids=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int n){throw new AssertionError("unexpected fluid event");}
            public void sound(BlockPos p,String key){throw new AssertionError("unexpected fluid sound");}
            public void blockChanged(BlockPos p){throw new AssertionError("terrain change");}
        },new Random(0),1,2,false,true,true);
        var physics=new LiveItemPhysics(level,shapes,-64,320,play,()->true,()->false);
        physics.residentFluids(new LiveFluidCurrents(play,fluids));physics.nativeGroundPosts(p->{throw new AssertionError("unexpected land");});
        var bodyOwner=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);
        bodyOwner.bindNativeSavedConstructorReservations(new StockConstructorReservations(new RegionCounters.Seeds(base,0),0));
        bodyOwner.bindResidentIdleAmbient(s->{throw new AssertionError("unexpected ambient/other goal");});
        for(var at:all)bodyOwner.activate(at);
        return bodyOwner;
    }
    private static StockFloatGoal.State state(LiveItemEntities owner)throws Exception{
        var m=LiveItemEntities.class.getDeclaredField("mobs");m.setAccessible(true);
        var live=m.get(owner);var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        var body=((Map<?,?>)rows.get(live)).get(ID);
        // A baseline has no exact private state; do not fail before observing
        // the actual erroneous vertical movement on its first positive turn.
        try{var f=body.getClass().getDeclaredField("floatGoal");f.setAccessible(true);return (StockFloatGoal.State)f.get(body);}
        catch(NoSuchFieldException baseline){return null;}
    }
    private static int route(Path path,TicketedStockLevel level,List<ChunkPos> all,String species,int scenario,boolean noGravity)throws Exception{
        long base=scenario==3?150:155;int partialWetJumps=0;
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(species,scenario,noGravity,"")),0,()->{});
        for(int segment=0;segment<2;segment++){
            var o=open(level,new ItemEntityAnvil(path),all,base);var before=o.loadedColumns();
            for(int t=1;t<=(segment==0?4:2);t++){
                var key=scenario+":"+noGravity+":"+segment+":"+t;
                var nativeRow=NATIVE.get(key);String why=species+"/"+key;
                level.clearResidentReadSlots();o.tick(List.of(C),segment*4+t,2);
                var view=o.mobViews().getFirst();eq(view.uuid(),ID,why+" held owner");
                eq(Double.doubleToRawLongBits(view.position().y()),Long.parseUnsignedLong(nativeRow[8]),why+" native pose");
                eq(Double.doubleToRawLongBits(view.velocity().y()),Long.parseUnsignedLong(nativeRow[9]),why+" native delta");
                eq(view.position().x(),8.5,why+" fixed x");eq(view.position().z(),8.5,why+" fixed z");
                eq(view.velocity().x(),0.,why+" fixed vx");eq(view.velocity().z(),0.,why+" fixed vz");
                eq(view.ground(),false,why+" no ground");eq(view.health(),10F,why+" no damage");
                var state=state(o);if(state==null)throw new AssertionError(why+" no native float receipt");
                eq(state.random().seed(),Long.parseLong(nativeRow[10]),why+" native complete body draw stream");
                eq(state.running(),Boolean.parseBoolean(nativeRow[6]),why+" native running goal");
                if(!Boolean.parseBoolean(nativeRow[5])&&state.running()&&Boolean.parseBoolean(nativeRow[7])
                        &&Double.longBitsToDouble(Long.parseUnsignedLong(nativeRow[4]))<=.4)partialWetJumps++;
                eq(level.residentReadSlots(),List.of(C.pack()),why+" held FULL only");eq(o.loadedColumns(),before,why+" no new admission");
                o.flush(segment*4+t,()->{});var saved=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
                eq(saved.get("Pos"),vec(view.position()),why+" actual physical pose");
                eq(saved.get("Motion"),vec(view.velocity()),why+" actual physical delta");
                eq(saved.get("fall_distance"),new DoubleTag(0),why+" water resets fall");
                eq(saved.get("Air"),new ShortTag((short)300),why+" dry eyes");
                eq(saved.containsKey("floatGoal"),false,why+" transient selector not serialized");
            }
            o.unload(C); // actual cold physical transfer; next native body count/selector starts anew.
        }
        return partialWetJumps;
    }
    private static float bodyRotation(LiveItemEntities owner)throws Exception{
        var m=LiveItemEntities.class.getDeclaredField("mobs");m.setAccessible(true);
        var rows=LiveResidentMobs.class.getDeclaredField("mobs");rows.setAccessible(true);
        var mob=((Map<?,?>)rows.get(m.get(owner))).get(ID);
        var look=mob.getClass().getDeclaredField("look");look.setAccessible(true);
        var body=ResidentLookControl.class.getDeclaredField("body");body.setAccessible(true);
        return body.getFloat(look.get(mob));
    }
    private static int[] lookRoute(Path path,TicketedStockLevel level,List<ChunkPos> all,int at)throws Exception{
        long base=at==1?372:312;String species=at==0?"cow":at==1?"pig":"mooshroom";
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(species,at==2?5:4,true,"")),0,()->{});
        int starts=0,stops=0,negativePartial=0,combined=0,turns=0;
        for(int segment=0;segment<2;segment++){
            var o=open(level,new ItemEntityAnvil(path),all,base);var before=o.loadedColumns();boolean wasLooking=false;
            int n=segment==1?2:at==2?4:46;
            for(int tick=1;tick<=n;tick++){
                var key=at+":"+segment+":"+tick;var r=NATIVE_LOOK.get(key);String why=species+"/look/"+key;
                level.clearResidentReadSlots();o.tick(List.of(C),++turns,2);
                var view=o.mobViews().getFirst();eq(view.uuid(),ID,why+" held body");
                eq(Float.floatToRawIntBits(view.headYaw()),Integer.parseUnsignedInt(r[11]),why+" native head turn");
                eq(Float.floatToRawIntBits(bodyRotation(o)),Integer.parseUnsignedInt(r[12]),why+" native body turn");
                eq(Float.floatToRawIntBits(view.pitch()),Integer.parseUnsignedInt(r[13]),why+" native look pitch");
                eq(Double.doubleToRawLongBits(view.position().y()),Long.parseUnsignedLong(r[14]),why+" native Y");
                eq(Double.doubleToRawLongBits(view.velocity().y()),Long.parseUnsignedLong(r[15]),why+" native delta Y");
                eq(view.position().x(),8.5,why+" no X travel");eq(view.position().z(),8.5,why+" no Z travel");
                eq(view.velocity().x(),0.,why+" no X delta");eq(view.velocity().z(),0.,why+" no Z delta");
                eq(view.health(),10F,why+" no damage");eq(view.ground(),false,why+" no collision");
                var state=state(o);if(state==null)throw new AssertionError(why+" no native active selector receipt");
                eq(state.random().seed(),Long.parseLong(r[16]),why+" body random stream");
                eq(state.running(),Boolean.parseBoolean(r[5]),why+" Float running");
                boolean looking=Boolean.parseBoolean(r[7]);eq(state.look()!=null,looking,why+" actual look flag");
                if(looking){
                    eq(state.look().time(),Integer.parseInt(r[8]),why+" look countdown");
                    eq(Double.doubleToRawLongBits(state.look().relX()),Long.parseUnsignedLong(r[9]),why+" native look offset X");
                    eq(Double.doubleToRawLongBits(state.look().relZ()),Long.parseUnsignedLong(r[10]),why+" native look offset Z");
                    if(!Boolean.parseBoolean(r[4])&&state.look().time()<0)negativePartial++;
                    if(state.running()&&Boolean.parseBoolean(r[6]))combined++;
                    if(!wasLooking)starts++;
                }else if(wasLooking)stops++;
                wasLooking=looking;
                eq(level.residentReadSlots(),List.of(C.pack()),why+" actual held FULL only");eq(o.loadedColumns(),before,why+" no admission");
                o.flush(turns,()->{});var saved=new ItemEntityAnvil(path).read(C).entities().getFirst().children();
                eq(saved.get("Pos"),vec(view.position()),why+" physical pose");eq(saved.get("Motion"),vec(view.velocity()),why+" physical delta");
                eq(saved.get("Rotation"),new ResidentRotation(view.yaw(),view.pitch()).save(),why+" physical rotation");
                eq(saved.containsKey("lookGoal"),false,why+" transient look not serialized");
                eq(saved.get("Air"),new ShortTag((short)300),why+" dry eyes");
            }
            o.unload(C);
        }
        return new int[]{starts,stops,negativePartial,combined,turns};
    }
    private static void boundaryOrRefused(Path path,TicketedStockLevel level,List<ChunkPos> all,String kind)throws Exception{
        var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(C,List.of(row(kind.equals("sheep")?"sheep":kind.equals("eyes")?"pig":"cow",1,true,kind)),0,()->{});
        var o=open(level,disk,all,155);
        if(kind.equals("eyes")){
            // The complete ordinary Float base cut now also owns
            // submerged eyes with positive Air, before any drowning.
            eq(state(o)!=null,true,"actual submerged ordinary Float constructor");
            o.tick(List.of(C),1,2);
            eq(state(o)!=null,true,"actual submerged Float owner retains complete stream");
            eq(o.mobViews().getFirst().air(),299,"native submerged eyes decrement before travel");
        }else eq(state(o),null,"ineligible saved source not selected");
        o.flush(1,()->{});eq(disk.read(C).entities().size(),1,"physical retained ordinary owner");
    }
    public static void main(String[] args)throws Exception{
        try(var in=Objects.requireNonNull(StockFloatGoalOwnerTest.class.getResourceAsStream("stock-float-goal-source.tsv"))){
            for(String line:new String(in.readAllBytes(),java.nio.charset.StandardCharsets.US_ASCII).lines().toList()){
                var row=line.split(":");
                if(row[0].equals("look")){NATIVE_LOOK.put(String.join(":",Arrays.copyOfRange(row,1,4)),row);continue;}
                if(row[0].equals("refused")){eq(line,"refused:13:true","native Stroll chance prefix");continue;}
                NATIVE.put(String.join(":",Arrays.copyOf(row,4)),row);
            }
        }
        eq(NATIVE.size(),48,"native original rows");eq(NATIVE_LOOK.size(),102,"native positive look rows");Path assets=Path.of(Objects.requireNonNull(System.getenv("CALCITE_TEST_PLAY_ASSETS")));
        Path tmp=Files.createTempDirectory("stock-float-goal"),root=tmp.resolve("world");
        try{
            var p=new OrderedProperties();p.set("level-seed","155");p.set("level-type","minecraft:flat");p.set("generate-structures","false");
            p.set("generator-settings","{\"biome\":\"minecraft:plains\",\"layers\":[{\"height\":128,\"block\":\"minecraft:stone\"},"
                    +"{\"height\":1,\"block\":\"minecraft:water\"}],\"structure_overrides\":[]}");
            StockWorldInitializer.createFromProperties(root,assets,p,false,VerifiedVanillaBundle.open(assets.resolve("server-26.4.1.jar")));
            var all=new ArrayList<ChunkPos>();for(int z=-1;z<=1;z++)for(int x=-1;x<=1;x++)all.add(new ChunkPos(x,z));
            var folder=root.resolve("dimensions/minecraft/overworld/region");var physical=new LinkedHashMap<ChunkPos,byte[]>();
            try(var world=SavedWorldStart.open(root)){
                var g=world.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
                for(var at:all){var c=g.begin(at);while(c.advance()){}
                    var doc=FreshStockLighting.finish(at,c.take().orElseThrow(),true,TICKS,0).document();
                    try(var out=AnvilRegionFile.open(folder,at.regionX(),at.regionZ(),true)){doc.writeTo(out,AnvilCompression.DEFLATE,1);}
                    physical.put(at,raw(folder,at));}
            }
            try(var world=SavedWorldStart.open(root)){
                var g=world.stockGeneration(DIM,SurfaceAssets.open(assets.resolve("surface.json.gz")),
                        CarverAssets.open(assets.resolve("carvers.json.gz")),assets.resolve("features.gz"),null);
                var disk=world.openStockChunkStorage(DIM,g.settings(),TICKS,FreshStockLighting::project);
                try(var level=new TicketedStockLevel(4,1,disk,g,new Immediate(),true,TICKS,()->0L,BOUNDS);var hold=level.holdSpawn(C)){
                    level.restoreTickets(all.stream().map(at->new TicketSavedData.Restored(at,new ChunkTickets.Ticket(ChunkTickets.Type.ENDER_PEARL,31))).toList());
                    for(var at:all)StockLocalBlockCommandOwnerTest.load(level,at);
                    level.promoteWaitingBodies();level.settleBetweenTicks();
                    eq(level.block(new BlockPos(8,64,8)).orElseThrow(),VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:water")),"actual saved stock source water");
                    int routes=0,partial=0;
                    for(String species:List.of("cow","pig","mooshroom"))for(int scenario=0;scenario<4;scenario++)for(boolean gravity:new boolean[]{false,true}){
                        partial+=route(tmp.resolve("body-"+routes),level,all,species,scenario,gravity);routes++;}
                    eq(partial,6,"actual positive shallow partial-tick jumps");
                    var looks=new int[5];
                    for(int at=0;at<3;at++){
                        var result=lookRoute(tmp.resolve("look-"+at),level,all,at);
                        for(int i=0;i<looks.length;i++)looks[i]+=result[i];
                    }
                    eq(looks[0],5,"actual look starts, including cold resets");eq(looks[1],2,"actual look stops");
                    eq(looks[2],2,"negative-time partial passes keep looking");eq(looks[3],2,"Float and LookAround run simultaneously");
                    eq(looks[4],102,"actual native look turns");
                    for(String kind:List.of("eyes","sheep","noai","horizontal"))boundaryOrRefused(tmp.resolve("boundary-"+kind),level,all,kind);
                    for(var before:physical.entrySet())eq(Arrays.equals(before.getValue(),raw(folder,before.getKey())),true,"unchanged physical terrain");
                    System.out.println("3 actual physical RandomLookAround routes / "+looks[4]+" native exact head/body/timer/RNG turns, "+looks[0]+" starts, "+looks[1]+" stops, "+looks[2]+" negative-time partial ticks, "+looks[3]+" simultaneous float jumps, 3 cold resets");
                    System.out.println(routes+" actual routes / "+routes*6+" native exact body/goal/RNG turns, "+partial+" positive shallow partial jumps, "+routes+" physical cold resets, four refusals (positive Stroll destination separately tested by StockFloatWetStrollOwnerTest)");
                }
            }
        }finally{try(var files=Files.walk(tmp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
    }
}
