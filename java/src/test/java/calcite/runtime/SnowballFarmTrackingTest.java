package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** A stock thrown-item owner, actual saved entities and the per-viewer packet tracker. */
public final class SnowballFarmTrackingTest {
    static final int BALLS=6900;
    static final List<ChunkPos> COLUMNS=List.of(new ChunkPos(0,0),new ChunkPos(1,0),new ChunkPos(2,0));
    static final Vec3 VIEWER=new Vec3(24,64,8);
    static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        LiveItemEntities owner;boolean wall,observe;List<LiveSnowballs.View> observed;
        public boolean available(ChunkPos p){return COLUMNS.contains(p);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("no other movement");}
        public LiveItemEntities.Fluid fluid(Vec3 p){
            if(observe)observed=owner.snowballViews(); // callback can observe the intermediate state
            return LiveItemEntities.Fluid.WATER;
        }
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
        public BlockRaycast.Hit traceProjectile(Vec3 from,Vec3 to){
            return wall?new BlockRaycast.Hit(to,FlowingFluid.Direction.WEST,new calcite.game.BlockPos((int)to.x(),(int)to.y(),(int)to.z()),false,false):null;
        }
    }
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static ListTag vec(double x,double y,double z){return new ListTag(6,List.of(new DoubleTag(x),new DoubleTag(y),new DoubleTag(z)));}
    private static UUID uuid(int id){return new UUID(0x731558L,id);}
    private static CompoundTag ball(int index,int cx,CompoundTag stack){
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid(index)));
        f.put("Pos",vec(16*cx+7.25+(index%8)*.02,64.25+(index%4)*.01,7.75));
        f.put("Motion",vec(.01+(index%7)*.002,.02,.01));f.put("NoGravity",new ByteTag((byte)1));
        f.put("Item",stack);f.put("Rotation",new ListTag(5,List.of(new FloatTag(5),new FloatTag(10))));
        return new CompoundTag(f);
    }
    static LiveItemEntities scene(Path root,World world,int n)throws Exception {
        var storage=new ItemEntityAnvil(root);
        var stack=StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:snowball"),1,List.of()));
        for(int c=0;c<COLUMNS.size();c++){
            var rows=new ArrayList<CompoundTag>();
            for(int i=c;i<n;i+=COLUMNS.size())rows.add(ball(i,c,stack));
            storage.initializeIfAbsent(COLUMNS.get(c),rows,0,()->{});
        }
        var ids=new AtomicInteger();
        var owner=new LiveItemEntities(world,storage,ids::incrementAndGet,()->uuid(200000+ids.get()));
        world.owner=owner;
        for(var c:COLUMNS)owner.activate(c);
        return owner;
    }
    private static void frames(DataOutputStream out,List<byte[]> packets)throws Exception {
        out.writeInt(packets.size());for(byte[] p:packets){out.writeInt(p.length);out.write(p);}
    }
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){var map=new TreeMap<String,Tag>();c.children().forEach((k,v)->map.put(k,canonical(v)));return new CompoundTag(map);}
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(SnowballFarmTrackingTest::canonical).toList());
        return tag;
    }
    private static void saves(DataOutputStream out,Path root,int expected)throws Exception {
        var store=new ItemEntityAnvil(root);int n=0;
        for(var c:COLUMNS){var s=store.read(c);n+=s.entities().size();byte[] b=NbtCodec.writeNamed(new Named("",canonical(s.root())));out.writeInt(b.length);out.write(b);}
        eq(n,expected);
    }
    static String witness(Path root,OutputStream sink)throws Exception {
        var md=MessageDigest.getInstance("SHA-256");
        try(var out=new DataOutputStream(new java.security.DigestOutputStream(sink,md))){
            var world=new World();var owner=scene(root,world,BALLS);
            var tracker=new LiveSnowballTracker(1);var second=new LiveSnowballTracker(1);
            var original=owner.snowballViews();eq(original.size(),BALLS);
            var init=tracker.refresh(original,owner.snowballBursts(),VIEWER,c->true);eq(init.size(),2*BALLS);frames(out,init);
            frames(out,second.refresh(original,owner.snowballBursts(),VIEWER,c->c.x()!=1));
            owner.tick(COLUMNS,1,2);
            var moved=owner.snowballViews();eq(moved.size(),BALLS);
            if(moved.getFirst().position().equals(original.getFirst().position()))throw new AssertionError("old snapshot mutated or stale");
            frames(out,tracker.refresh(moved,owner.snowballBursts(),VIEWER,c->true));
            frames(out,second.refresh(moved,owner.snowballBursts(),VIEWER,c->c.x()!=0));
            owner.flush(1,()->{});saves(out,root,BALLS);
            // Unload/reactivate stresses index/caches, and changes entity IDs; previous viewer state must still pair correctly.
            owner.unload(COLUMNS.getLast());eq(owner.snowballViews().size(),BALLS-BALLS/3);
            frames(out,tracker.refresh(owner.snowballViews(),owner.snowballBursts(),VIEWER,c->true));
            owner.activate(COLUMNS.getLast());eq(owner.snowballViews().size(),BALLS);
            tracker.reset();frames(out,tracker.refresh(owner.snowballViews(),owner.snowballBursts(),VIEWER,c->true));
            world.wall=true;var calls=new AtomicInteger();
            owner.projectileImpact(event->{calls.incrementAndGet();return true;});
            owner.tick(COLUMNS,2,2);eq(calls.get(),BALLS);eq(owner.snowballViews().size(),0);
            eq(owner.snowballBursts().size(),4096); // bounded native-style event history
            var hits=tracker.refresh(owner.snowballViews(),owner.snowballBursts(),VIEWER,c->true);eq(hits.size(),4097);frames(out,hits);
            frames(out,tracker.refresh(owner.snowballViews(),owner.snowballBursts(),VIEWER,c->true));
            owner.flush(2,()->{});saves(out,root,0);
        }
        return HexFormat.of().formatHex(md.digest());
    }
    private static void callbackObservation(Path root)throws Exception {
        var w=new World();var owner=scene(root,w,1);
        var before=owner.snowballViews().getFirst();w.observe=true;
        owner.tick(COLUMNS,1,2);
        var after=owner.snowballViews().getFirst();
        var observed=w.observed.getFirst();eq(observed.position(),after.position());eq(observed.yaw(),before.yaw());
        if(after.yaw()==before.yaw())throw new AssertionError("rotation must change after fluid callback");
        eq(before.yaw(),5F);
        w.wall=true;owner.projectileImpact(impact->{eq(owner.snowballViews().size(),1);return true;});
        owner.tick(COLUMNS,2,2);eq(owner.snowballViews(),List.of());
    }
    static void cleanup(Path root)throws Exception{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("snowball-farm-tracking");
        try{
            String hash=witness(root,args.length==0?OutputStream.nullOutputStream():Files.newOutputStream(Path.of(args[0])));
            eq(hash,"e00cc8dec87bd8d312e339dcefd04947145f14fc2d830b35e292da4f5c493fb4");
            callbackObservation(root.resolve("callback"));
            System.out.println("snowball farm packet/save SHA-256 "+hash);
        }finally{cleanup(root);}
    }
}
