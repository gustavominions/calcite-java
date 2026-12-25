package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.Vec3;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.lang.management.ManagementFactory;
import java.security.MessageDigest;

/** Full owner flush, with large clean resident population and sparse dirty columns. */
public final class DirtyItemSaveBench {
    private static final class Level implements LiveItemEntities.World,calcite.game.ExperienceOrb.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static final CompoundTag STACK=new CompoundTag(Map.of("id",new StringTag("minecraft:apple"),"count",new IntTag(1)));
    private static CompoundTag row(ChunkPos pos,int n,int j){
        var m=new LinkedHashMap<String,Tag>();
        m.put("id",new StringTag("minecraft:item"));m.put("UUID",LiveItemEntities.uuidTag(new UUID(1,n*64L+j)));
        m.put("Pos",new ListTag(6,List.of(new DoubleTag(pos.x()*16+2+j%8),new DoubleTag(64),new DoubleTag(pos.z()*16+2+j/8))));
        m.put("NoGravity",new ByteTag((byte)1));m.put("Age",new ShortTag((short)0));m.put("PickupDelay",new ShortTag((short)32767));m.put("Item",STACK);
        return new CompoundTag(m);
    }
    private static ChunkPos cleanPos(int n){return new ChunkPos(n%16,n/16);}
    private static ChunkPos dirtyPos(int n){return new ChunkPos(n%16,16+n/16);}
    private static void init(Path dir,int clean)throws Exception{
        Files.createDirectories(dir);var s=new ItemEntityAnvil(dir);var before=new LinkedHashMap<ChunkPos,ItemEntityAnvil.Snapshot>();var after=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        for(int n=0;n<clean;n++){
            var pos=cleanPos(n);var rows=new ArrayList<CompoundTag>();for(int j=0;j<64;j++)rows.add(row(pos,n,j));before.put(pos,s.read(pos));after.put(pos,rows);
        }
        s.write(before,after,1,()->{});
    }
    public static void main(String[] args)throws Exception {
        var dir=Path.of(args[1]);int clean=Integer.parseInt(args[2]);
        if(args[0].equals("init")){init(dir,clean);return;}
        int count=Integer.parseInt(args[3]);var s=new ItemEntityAnvil(dir);var ids=new AtomicInteger();var owner=new LiveItemEntities(new Level(),s,ids::incrementAndGet,()->new UUID(2,ids.get()));
        for(int n=0;n<clean;n++)owner.activate(cleanPos(n));
        Stack stack=Objects.requireNonNull(StockItemData.fromSavedPlay(STACK).stack());
        int rounds=args.length>4?Integer.parseInt(args[4]):1;
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);var t=Thread.currentThread().threadId();
        long wall=0,cpu=0,alloc=0;
        for(int round=0;round<rounds;round++) {
            for(int n=0;n<count;n++) {
                var p=dirtyPos(n);
                for(int j=0;j<3;j++)if(owner.drop(null,stack,new Vec3(p.x()*16+2+j,64,p.z()*16+3),new Vec3(0,0,0),32767).isEmpty())throw new AssertionError("drop refused");
            }
            long w=System.nanoTime(),c=bean.getCurrentThreadCpuTime(),a=bean.getThreadAllocatedBytes(t);
            owner.flush(2,()->{});
            long dw=System.nanoTime()-w,dc=bean.getCurrentThreadCpuTime()-c,da=bean.getThreadAllocatedBytes(t)-a;
            System.out.printf(Locale.ROOT,"round=%d wall_ms=%.3f cpu_ms=%.3f alloc=%d%n",round,dw/1e6,dc/1e6,da);
            if(rounds==1||round>=4){wall+=dw;cpu+=dc;alloc+=da;}
        }
        var digest=MessageDigest.getInstance("SHA-256");long bytes=0;
        for(int n=0;n<count;n++) {
            var p=dirtyPos(n);var snap=s.read(p);if(snap.entities().size()!=3*rounds)throw new AssertionError("rows "+p);var body=NbtCodec.writeNamed(new NbtCodec.Named("",snap.root()));
            bytes+=body.length;digest.update(body);owner.unload(p);owner.activate(p);
        }
        if(owner.views().size()!=clean*64+count*3*rounds)throw new AssertionError("lost entities");
        System.out.printf(Locale.ROOT,"dirty=%d clean=%d wall_ms=%.3f cpu_ms=%.3f alloc=%d body_bytes=%d sha=%s%n",count,clean*64,wall/1e6,cpu/1e6,alloc,bytes,HexFormat.of().formatHex(digest.digest()));
    }
}
