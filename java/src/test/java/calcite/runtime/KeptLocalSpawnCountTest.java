package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** A saved stock root can occupy a native local cap without running its Java AI. */
public final class KeptLocalSpawnCountTest {
    private static final ChunkPos CURRENT=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final UUID SAVED=new UUID(1806,500);
    private static void eq(Object got,Object want){if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private record Case(String known,String kept,int count,ChunkPos other,double player2,int tracked,boolean persistent){}
    private static final List<Case> CASES=List.of(
            new Case("cow","horse",9,new ChunkPos(7,0),328,578,false),
            new Case("zombie","skeleton",69,new ChunkPos(7,0),328,578,false),
            new Case("cow","horse",9,new ChunkPos(7,0),328,578,true),
            new Case("cow","horse",9,new ChunkPos(8,0),328,578,false),
            new Case("cow","horse",9,new ChunkPos(7,0),-112,408,false),
            new Case("cow","horse",8,new ChunkPos(7,0),328,578,false));
    private static CompoundTag body(UUID uuid,String species,ChunkPos col,boolean persistent){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+species));f.put("UUID",LiveItemEntities.uuidTag(uuid));
        f.put("Pos",vec(col.x()*16+8.5,64,col.z()*16+8.5));f.put("Motion",vec(0,0,0));
        f.put("Rotation",new ListTag(5,List.of(new FloatTag(0),new FloatTag(0))));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Health",new FloatTag(species.equals("cow")?10:20));
        f.put("PersistenceRequired",new ByteTag((byte)(persistent?1:0)));
        return new CompoundTag(f);
    }
    private static final class Terrain implements LiveItemEntities.World,ExperienceOrb.World{
        final LiveItemPhysics live;int origins;
        Terrain(TicketedStockLevel level)throws IOException{live=new LiveItemPhysics(level,MovementShapeCatalog.builtin(),-64,320);}
        public boolean available(ChunkPos p){return live.available(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("count moved a body");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return live.fluid(p);}
        public double groundFriction(Vec3 p){return live.groundFriction(p);}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return live.blocks(a);}
        public OptionalInt surface(int x,int z){origins++;return live.surface(x,z);}
        public boolean spawnOriginOpen(calcite.game.BlockPos p){return false;}
        public Optional<String> biome(calcite.game.BlockPos p){return live.biome(p);}
    }
    private static void follow(LiveItemEntities o,int id,double x){
        var p=new Vec3(x,100,8);
        o.followSnowballs(new UUID(1806,id),id,new Snapshot(new Physics(p,ZERO,false,false,false,false,null,false),
                new Angles(0,0),Profile.SURVIVAL,p,p,ZERO,0,0,0,false,0,true,false));
    }
    private static void install(TicketedStockLevel level,ChunkPos p)throws Exception{
        long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(8);
        do{
            level.settleBetweenTicks();level.startWork(p,true);level.startWork(p,false);level.promoteWaitingBodies();
            if(level.fullResident(p))return;
            Thread.sleep(1);
        }while(System.nanoTime()<until);
        throw new AssertionError("fixture FULL not installed: "+p);
    }
    private static LiveItemEntities owner(Terrain w,ItemEntityAnvil d,StockSpawnSettings settings,Case c)throws Exception{
        var o=new LiveItemEntities(w,d,new AtomicInteger()::incrementAndGet,UUID::randomUUID);
        o.spawnSettings(settings);o.spawnRules(()->true,()->c.known().equals("zombie"));
        o.naturalSpawn(event->{throw new AssertionError("closed origin spawned a mob");});
        o.activate(CURRENT);o.activate(c.other());
        eq(o.mobViews().size(),c.count());eq(o.views().size(),0);
        return o;
    }
    private static int phase(TicketedStockLevel level,Terrain w,LiveItemEntities o,Case c,boolean held,boolean useCut)throws Exception{
        follow(o,900,8);follow(o,901,c.player2());
        var listing=new LinkedHashMap<ChunkPos,Long>();listing.put(CURRENT,1L);if(held)listing.put(c.other(),2L);
        var candidates=new TicketedStockLevel.SpawnCandidates(c.tracked(),List.of(CURRENT));
        var cut=TicketedStockWorld.publishedFullEntityCut(level);
        eq(cut.contains(c.other()),held);check(cut.contains(CURRENT),"current FULL owner lost");
        long time=c.known().equals("zombie")?1:400;
        var inhabited=new ArrayList<ChunkPos>();w.origins=0;
        if(useCut)o.tickOwnedNatural(candidates,List.of(CURRENT),listing,time,1,new WorldgenRandom.Legacy(1806),inhabited::add,cut);
        else o.tickOwnedNatural(candidates,List.of(CURRENT),listing,time,1,new WorldgenRandom.Legacy(1806),inhabited::add);
        eq(inhabited,List.of(CURRENT));eq(o.mobViews().size(),c.count());eq(o.pendingTransfers(),false);
        return w.origins;
    }
    private static void run(Path path,StockSpawnSettings settings,Case c,int index,List<String> expected,CompoundTag kept,boolean old)throws Exception{
        var disk=new ItemEntityAnvil(path);var rows=new ArrayList<CompoundTag>();
        for(int i=0;i<c.count();i++)rows.add(body(new UUID(1806,i+1),c.known(),CURRENT,false));
        disk.initializeIfAbsent(CURRENT,rows,0,()->{});disk.initializeIfAbsent(c.other(),List.of(kept),0,()->{});
        var before=disk.read(c.other());
        try(var level=ResidentWaterFallTest.level(0);var current=level.holdSpawn(CURRENT)){
            var other=level.holdSpawn(c.other());
            try{
                install(level,CURRENT);install(level,c.other());var w=new Terrain(level);var o=owner(w,disk,settings,c);
                for(int stage=0;stage<2;stage++){
                    if(stage==1){other.close();level.settleBetweenTicks();check(!level.fullDemand().contains(c.other()),"not actually withdrawn");}
                    int want=index<0?1:Integer.parseInt(expected.get(index*3+stage).split("\\|")[5]);
                    eq(phase(level,w,o,c,stage==0,true),want);
                    eq(o.loadedColumns(),Set.of(CURRENT,c.other()));eq(disk.read(c.other()),before);
                    if(old)return;
                }
            }finally{other.close();}
        }
        // Physical re-admission of the same saved root, no speculative load or AI.
        try(var level=ResidentWaterFallTest.level(0);var current=level.holdSpawn(CURRENT);var other=level.holdSpawn(c.other())){
            install(level,CURRENT);install(level,c.other());var w=new Terrain(level);var o=owner(w,disk,settings,c);
            int want=index<0?1:Integer.parseInt(expected.get(index*3+2).split("\\|")[5]);
            eq(phase(level,w,o,c,true,true),want);
            // Null/legacy cut behavior stays as it was, not a hidden-row count.
            eq(phase(level,w,o,c,true,false),1);
            eq(disk.read(c.other()),before);
        }
    }
    private static CompoundTag replace(CompoundTag row,String key,Tag value){
        var f=new LinkedHashMap<>(row.children());f.put(key,value);return new CompoundTag(f);
    }
    public static void main(String[] args)throws Exception{
        String bundle=System.getenv("CALCITE_TEST_JIGSAW_BUNDLE");
        if(bundle==null)calcite.test.StandaloneSkip.missing("stock bundle");
        var settings=StockSpawnSettings.load(Path.of(bundle));eq(settings.category("minecraft:horse"),"creature");eq(settings.category("minecraft:skeleton"),"monster");
        List<String> expected;
        try(var in=Objects.requireNonNull(KeptLocalSpawnCountTest.class.getResourceAsStream("kept-local-spawn-count-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            expected=r.lines().toList();
        }
        eq(expected.size(),18);var root=Files.createTempDirectory("kept-local-spawn");
        try{
            boolean old=args.length>0;
            for(int i=0;i<(old?1:CASES.size());i++){
                var c=CASES.get(i);run(root.resolve("case-"+i),settings,c,i,expected,body(SAVED,c.kept(),c.other(),c.persistent()),old);
            }
            if(!old){
                for(var species:List.of("creeper","spider","slime")){
                    eq(settings.category("minecraft:"+species),"monster");
                    var base=CASES.get(1);
                    var extra=new Case(base.known(),species,base.count(),base.other(),base.player2(),base.tracked(),false);
                    run(root.resolve(species),settings,extra,1,expected,body(SAVED,species,extra.other(),false),false);
                }
                var c=CASES.getFirst();var row=body(SAVED,c.kept(),c.other(),false);
                run(root.resolve("relationship"),settings,c,-1,expected,replace(row,"leash",new CompoundTag(Map.of())),false);
                run(root.resolve("misplaced"),settings,c,-1,expected,replace(row,"Pos",vec(8.5,64,8.5)),false);
                run(root.resolve("bucket"),settings,c,-1,expected,replace(row,"FromBucket",new ByteTag((byte)1)),false);
                // Further unproved stock relationships and ambiguous payloads
                // do not turn an opaque row into a loaded living entity.
                for(var key:List.of("Passengers","Vehicle","CustomName"))
                    eq(KeptStockSpawnCount.read(c.other(),replace(row,key,new StringTag("unproved"))),null);
                eq(KeptStockSpawnCount.read(c.other(),replace(row,"id",new StringTag("minecraft:enderman"))),null);
                eq(KeptStockSpawnCount.read(c.other(),replace(row,"PersistenceRequired",new IntTag(0))),null);
            }
            System.out.println("KeptLocalSpawnCountTest: 18 native local/global observations, 9 two-player physical withdraw/reopen scenes, 3 physically refused projections and legacy controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
