package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.io.*;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.security.MessageDigest;

/** Real ItemEntityAnvil flush/reopen of mixed supported residents and sparse dirty columns. */
public final class MixedResidentSaveBench {
    private static final class Level implements LiveItemEntities.World, ExperienceOrb.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static final List<String> TYPES=List.of("experience_orb","firework_rocket","snowball","pig","small_fireball");
    private static final int CLEAN_PER_TYPE=12, DIRTY_PER_TYPE=2;
    private static CompoundTag stack(String name){
        var m=new LinkedHashMap<String,Tag>();m.put("id",new StringTag("minecraft:"+name));m.put("count",new IntTag(1));return new CompoundTag(m);
    }
    private static ListTag vector(double x,double y,double z){
        return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));
    }
    private static CompoundTag resident(ChunkPos p,long serial,String type,int local) {
        var m=new LinkedHashMap<String,Tag>();
        m.put("id",new StringTag("minecraft:"+type));
        m.put("UUID",LiveItemEntities.uuidTag(new UUID(1948,serial)));
        m.put("Pos",vector(p.x()*16+1+local%12,64+(local%2),p.z()*16+1+(local/12)%12));
        m.put("Motion",vector(0,0,0));m.put("Rotation",ResidentRotation.ZERO.save());
        switch(type) {
            case "experience_orb" -> {
                m.put("Value",new ShortTag((short)3));m.put("Count",new IntTag(1));m.put("Age",new ShortTag((short)0));
                m.put("Health",new ShortTag((short)5));
            }
            case "firework_rocket" -> {
                m.put("FireworksItem",stack(type));m.put("Life",new IntTag(0));m.put("LifeTime",new IntTag(30));
            }
            case "snowball" -> m.put("Item",stack(type));
            case "pig" -> m.put("Health",new FloatTag(10));
            case "small_fireball" -> m.put("acceleration_power",new DoubleTag(.1));
            case "armor_stand" -> m.put("Marker",new ByteTag((byte)1));
            default -> throw new AssertionError(type);
        }
        return new CompoundTag(m);
    }
    private static ChunkPos cleanPos(int i){return new ChunkPos(i&15,i>>>4);}
    private static ChunkPos dirtyPos(int i){return new ChunkPos(-1-(i&15),-1-(i>>>4));}
    private static void init(Path dir,int clean,int dirty)throws Exception {
        Files.createDirectories(dir);var storage=new ItemEntityAnvil(dir);
        var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();
        var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        long serial=0;
        for(int i=0;i<clean+dirty;i++) {
            boolean cleanColumn=i<clean;var p=cleanColumn?cleanPos(i):dirtyPos(i-clean);
            int repeats=cleanColumn?CLEAN_PER_TYPE:DIRTY_PER_TYPE;
            var rows=new ArrayList<CompoundTag>();
            // Interleave different resident types deliberately. The flush must preserve per-type insertion.
            for(int j=0;j<repeats;j++)for(String type:TYPES.reversed())rows.add(resident(p,++serial,type,j));
            if(!cleanColumn)rows.add(resident(p,++serial,"armor_stand",0));
            before.put(p,storage.read(p));after.put(p,rows);
        }
        storage.write(before,after,1,()->{});
    }
    private static void assertCounts(LiveItemEntities owner,int clean,int dirty,int rounds){
        int count=clean*CLEAN_PER_TYPE+dirty*DIRTY_PER_TYPE;
        if(owner.orbViews().size()!=count+dirty||owner.fireworkViews().size()!=count+dirty
                ||owner.snowballViews().size()!=count||owner.mobViews().size()!=count||owner.blazeFireballViews().size()!=count
                ||owner.views().size()!=dirty*rounds)throw new AssertionError("resident counts");
    }
    private static List<String> ids(List<CompoundTag> rows){
        return rows.stream().map(r->((StringTag)r.children().get("id")).value()).toList();
    }
    private static List<String> expectedTypes(int rounds) {
        var ids=new ArrayList<String>();ids.add("minecraft:armor_stand");
        for(int i=0;i<rounds;i++)ids.add("minecraft:item");
        for(var type:TYPES)for(int i=0;i<DIRTY_PER_TYPE+(type.equals("experience_orb")||type.equals("firework_rocket")?1:0);i++)ids.add("minecraft:"+type);
        return ids;
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var sorted=new TreeMap<String,Tag>();c.children().forEach((k,v)->sorted.put(k,canonical(v)));return new CompoundTag(sorted);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(MixedResidentSaveBench::canonical).toList());
        return tag;
    }
    private static byte[] encode(Tag root)throws Exception{return NbtCodec.writeNamed(new NbtCodec.Named("",root));}
    public static void main(String[] args)throws Exception {
        Path dir=Path.of(args[1]);int clean=Integer.parseInt(args[2]),dirty=Integer.parseInt(args[3]);
        if(args[0].equals("init")){init(dir,clean,dirty);return;}
        int rounds=Integer.parseInt(args[4]);
        var storage=new ItemEntityAnvil(dir);
        var num=new AtomicInteger();
        var owner=new LiveItemEntities(new Level(),storage,num::incrementAndGet,()->new UUID(941,num.get()));
        var cleanDigests=new LinkedHashMap<ChunkPos,Optional<String>>();
        for(int i=0;i<clean;i++){
            var p=cleanPos(i);owner.activate(p);cleanDigests.put(p,storage.read(p).digest());
        }
        for(int i=0;i<dirty;i++)owner.activate(dirtyPos(i));
        var rocket=Objects.requireNonNull(StockItemData.fromSavedPlay(stack("firework_rocket")).stack());
        Stack apple=Objects.requireNonNull(StockItemData.fromSavedPlay(stack("apple")).stack());
        var random=new Random(42);
        // New residents inserted in reverse column order, interleaved with dirty item writes.
        for(int i=dirty-1;i>=0;i--){
            var p=dirtyPos(i);var at=new Vec3(p.x()*16+5,66,p.z()*16+7);
            if(!owner.launchFirework(rocket,at,random))throw new AssertionError("rocket refused");
            owner.prepareExperience(at,1).run();
        }
        assertCounts(owner,clean,dirty,0);
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        bean.setThreadAllocatedMemoryEnabled(true);
        for(int round=0;round<rounds;round++){
            for(int i=0;i<dirty;i++){
                int n=(round%2==0?i:dirty-1-i);
                var p=dirtyPos(n);var at=new Vec3(p.x()*16+3+(round%5),64,p.z()*16+11);
                if(owner.drop(null,apple,at,new Vec3(0,0,0),32767).isEmpty())throw new AssertionError("drop refused");
            }
            long a=bean.getCurrentThreadAllocatedBytes(),c=bean.getCurrentThreadCpuTime(),w=System.nanoTime();
            owner.flush(round+2,()->{});
            System.out.printf(Locale.ROOT,"round=%d wall_ms=%.6f cpu_ms=%.6f alloc=%d%n",round,(System.nanoTime()-w)/1e6,
                    (bean.getCurrentThreadCpuTime()-c)/1e6,bean.getCurrentThreadAllocatedBytes()-a);
            if(owner.pendingTransfers())throw new AssertionError("pending after flush");
        }
        var digest=MessageDigest.getInstance("SHA-256");
        long bodyBytes=0;
        try(var raw=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(dir.resolve("witness.raw"))));
            var canon=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(dir.resolve("witness.canonical"))))) {
            for(int i=0;i<dirty;i++) {
                var p=dirtyPos(i);var snap=storage.read(p);
                if(!ids(snap.entities()).equals(expectedTypes(rounds)))throw new AssertionError("row order: "+ids(snap.entities()));
                var orig=encode(snap.root());var sorted=encode(canonical(snap.root()));
                raw.writeInt(orig.length);raw.write(orig);canon.writeInt(sorted.length);canon.write(sorted);
                bodyBytes+=orig.length;digest.update(sorted);
                owner.unload(p);owner.activate(p);
                if(!storage.read(p).digest().equals(snap.digest()))throw new AssertionError("reopen changed");
            }
        }
        for(var row:cleanDigests.entrySet())if(!storage.read(row.getKey()).digest().equals(row.getValue()))
            throw new AssertionError("clean resident column changed");
        assertCounts(owner,clean,dirty,rounds);
        if(args.length>5&&args[5].equals("conflict")) {
            for(int i=0;i<dirty;i++){var p=dirtyPos(i);owner.drop(null,apple,new Vec3(p.x()*16+7,64,p.z()*16+5),new Vec3(0,0,0),32767);}
            var last=dirtyPos(dirty-1);var old=storage.read(last);
            var edited=new ArrayList<>(old.entities());edited.add(resident(last,Long.MAX_VALUE,"armor_stand",0));
            storage.write(Map.of(last,old),Map.of(last,edited),rounds+2,()->{});
            var before=new LinkedHashMap<ChunkPos,Optional<String>>();
            for(int i=0;i<dirty;i++){var p=dirtyPos(i);before.put(p,storage.read(p).digest());}
            try{
                owner.flush(rounds+3,()->{throw new AssertionError("partial write");});
                throw new AssertionError("stale save accepted");
            }catch(IOException expected){
                if(!owner.pendingTransfers())throw new AssertionError("pending lost");
            }
            for(var row:before.entrySet())if(!storage.read(row.getKey()).digest().equals(row.getValue()))
                throw new AssertionError("partial write after conflict");
        }
        System.out.printf(Locale.ROOT,"resident=%d dirty=%d rounds=%d body_bytes=%d sha=%s%n",clean*CLEAN_PER_TYPE*TYPES.size(),dirty,rounds,bodyBytes,HexFormat.of().formatHex(digest.digest()));
    }
}
