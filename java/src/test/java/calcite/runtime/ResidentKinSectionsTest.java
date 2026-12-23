package calcite.runtime;

import calcite.game.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.nio.file.*;
import java.util.*;
import java.util.function.UnaryOperator;

/** Actual CAL-2820/CAL-2888 goal acquisition/continuation and live section arrivals. */
public final class ResidentKinSectionsTest {
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static UUID id(int n){return new UUID(97,n);}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static Vec3 at(double x,double y,double z){return new Vec3(x,y,z);}
    private static CompoundTag row(int n,String name,Vec3 p,int age,int love,boolean noAi){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+name));
        f.put("UUID",LiveItemEntities.uuidTag(id(n)));f.put("Pos",vec(p));f.put("Motion",vec(ZERO));
        f.put("Age",new IntTag(age));f.put("InLove",new IntTag(love));f.put("NoAI",new ByteTag((byte)(noAi?1:0)));
        f.put("OnGround",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)1));f.put("PersistenceRequired",new ByteTag((byte)1));
        return new CompoundTag(f);
    }
    private static ChunkPos column(Vec3 p){return ChunkPos.containing(p.x(),p.z());}
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        final Set<ChunkPos> hidden=new HashSet<>();
        UnaryOperator<Vec3> move=p->p;
        public boolean available(ChunkPos c){return !hidden.contains(c);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(move.apply(p),ZERO,true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public boolean mobDrops(){return false;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private record Scene(LiveItemEntities owner,World world,ItemEntityAnvil store){}
    private static Scene scene(Path dir,List<CompoundTag> rows)throws Exception {
        var store=new ItemEntityAnvil(dir);var groups=new LinkedHashMap<ChunkPos,List<CompoundTag>>();
        for(var row:rows){var pos=SavedBodyMotion.vector(row.children().get("Pos"));groups.computeIfAbsent(column(pos),ignored->new ArrayList<>()).add(row);}
        for(var e:groups.entrySet())store.initializeIfAbsent(e.getKey(),e.getValue(),0,()->{});
        var w=new World();var o=new LiveItemEntities(w,store,new StockEntityIds(),UUID::randomUUID);
        for(var c:groups.keySet())o.activate(c);
        return new Scene(o,w,store);
    }
    private static void target(Scene s,boolean partner,int want){eq(s.owner.residentKinTarget(id(1),partner),want==0?null:id(want));}
    private static void tie(Path path,boolean partner,int axis)throws Exception{
        Vec3 self=axis==0?at(16,64,.5):axis==1?at(8,64,0):at(8,0,.5);
        // For x: lower coordinate first in packed section order. For z/y: nonnegative first.
        Vec3 first=axis==0?at(12,64,.5):axis==1?at(8,64,4):at(8,4,.5);
        Vec3 last=axis==0?at(20,64,.5):axis==1?at(8,64,-4):at(8,-4,.5);
        var s=scene(path,List.of(row(1,"cow",self,partner?0:-1000,partner?600:0,false),
                row(3,"cow",last,0,partner?600:0,true),row(2,"cow",first,0,partner?600:0,true)));
        s.owner.tick(List.of(column(self)),1,2);target(s,partner,partner?2:3);
        // Positive/negative packed order, ties independent of admission and entity tick list.
        if(axis<2&&!column(first).equals(column(self))){
            s.owner.flush(1,()->{});s.owner.unload(column(first));
            for(int t=2;t<=4;t++)s.owner.tick(List.of(column(self)),t,2);
            if(partner)target(s,true,3);
        }
    }
    private static void boxes(Path path)throws Exception{
        var s=scene(path.resolve("parent"),List.of(row(1,"cow",at(14.5,64,.5),-1000,0,false),
                row(2,"cow",at(14.5,69,.5),0,0,true),row(3,"cow",at(22.9,64,.5),0,0,true),
                row(4,"sheep",at(16.5,64,.5),0,0,true)));
        s.owner.tick(List.of(new ChunkPos(0,0)),1,2);target(s,false,3); // tall nearer cow outside 4-up acquisition; lateral distance 8.4 still intersects
        var hidden=scene(path.resolve("hidden"),List.of(row(1,"cow",at(16,64,.5),0,600,false),
                row(2,"cow",at(15,64,.5),0,600,true),row(3,"cow",at(19,64,.5),0,600,true)));
        hidden.world.hidden.add(new ChunkPos(0,0));hidden.owner.tick(List.of(new ChunkPos(1,0)),1,2);target(hidden,true,3);
        hidden.world.hidden.clear(); // a closer newly accessible candidate must not replace held partner
        for(int t=2;t<=4;t++)hidden.owner.tick(List.of(new ChunkPos(1,0)),t,2);target(hidden,true,3);
        var vertical=scene(path.resolve("partner"),List.of(row(1,"cow",at(8,64,.5),0,600,false),
                row(2,"cow",at(8,70,.5),0,600,true),row(3,"cow",at(8,72.1,.5),0,600,true)));
        vertical.owner.tick(List.of(new ChunkPos(0,0)),1,2);target(vertical,true,2);
        // Equal-distance within exactly one section: first for breed, last for parent.
        for(boolean p:List.of(false,true)){
            var order=scene(path.resolve("entry-"+p),List.of(row(1,"pig",at(8,64,8),p?0:-1000,p?600:0,false),
                    row(3,"pig",at(12,64,8),0,p?600:0,true),row(2,"pig",at(4,64,8),0,p?600:0,true)));
            order.owner.tick(List.of(new ChunkPos(0,0)),1,2);target(order,p,p?3:2);
        }
    }
    private static void moves(Path path)throws Exception{
        // A resident leaves its current section before the seeker's same turn. The target must be
        // visible in the new section immediately although that section wasn't ticking at turn start.
        var s=scene(path.resolve("move"),List.of(row(2,"cow",at(14,64,.5),0,600,false),
                row(1,"cow",at(15,64,.5),0,600,false),row(3,"cow",at(12,64,.5),0,600,true)));
        s.world.move=p->p.x()==14?at(17,64,.5):p;
        s.owner.tick(List.of(new ChunkPos(0,0)),1,2);target(s,true,2);
        // Move back across the boundary and check save/unload invalidation.
        s.world.move=p->p.x()==17?at(14,64,.5):p;
        s.owner.tick(List.of(new ChunkPos(0,0),new ChunkPos(1,0)),2,2);target(s,true,2);
        s.owner.flush(2,()->{});
        eq(s.store.read(new ChunkPos(1,0)).entities().isEmpty(),true);
        s.owner.unload(new ChunkPos(0,0));eq(s.owner.mobViews().isEmpty(),true);
        s.owner.activate(new ChunkPos(0,0));s.owner.tick(List.of(new ChunkPos(0,0)),3,2);target(s,true,2);
        // Block push crosses a section boundary before acquisition; resident moves immediately.
        var push=scene(path.resolve("push"),List.of(row(1,"sheep",at(8,15.5,8),-1000,0,false),
                row(3,"sheep",at(12,16,8),0,0,true),row(2,"sheep",at(4,15.99,8),0,0,true)));
        push.owner.pushResidentMobsUp(new calcite.game.BlockPos(4,15,8));
        push.owner.tick(List.of(new ChunkPos(0,0)),1,2);
        // Second parent moved into y=1 (same packed section as first adult), retains arrival order.
        eq(push.owner.mobViews().stream().filter(m->m.uuid().equals(id(2))).findFirst().orElseThrow().position().y(),16.);
        target(push,false,2);
        // Selected parents are held by identity beyond their acquisition AABB until 16 away.
        var far=scene(path.resolve("held-single"),List.of(row(1,"pig",at(14.5,64,8),-1000,0,false),
                row(2,"pig",at(21.5,64,8),0,0,false)));
        far.owner.tick(List.of(new ChunkPos(0,0)),1,2);target(far,false,2);
        far.world.move=p->p.x()==21.5?at(29,64,8):p;
        for(int t=2;t<=5;t++)far.owner.tick(List.of(new ChunkPos(0,0),new ChunkPos(1,0)),t,2);target(far,false,2);
        far.owner.flush(5,()->{});far.owner.unload(new ChunkPos(1,0));
        for(int t=6;t<=8;t++)far.owner.tick(List.of(new ChunkPos(0,0)),t,2);target(far,false,0);
    }
    private static void churn(Path path)throws Exception{
        var rows=new ArrayList<CompoundTag>();var active=new ArrayList<ChunkPos>();var parents=new ArrayList<ChunkPos>();
        for(int i=0;i<48;i++){
            int x=(i%8-4)*64,z=(i/8-3)*64;
            var child=at(x+15,64,z+8.5);var parent=at(x+19,64,z+8.5);
            rows.add(row(100+i,"chicken",child,-1000,0,false));
            rows.add(row(200+i,"chicken",parent,0,0,true));
            active.add(column(child));parents.add(column(parent));
        }
        var s=scene(path,rows);
        var order=new ArrayList<Integer>();for(int i=0;i<48;i++)order.add(i);
        Collections.shuffle(order,new Random(199));
        var absent=new HashSet<Integer>();
        for(int i=0;i<36;i++){int n=order.get(i);s.owner.unload(parents.get(n));absent.add(n);}
        for(int i=0;i<18;i++){int n=order.get(i);s.owner.activate(parents.get(n));absent.remove(n);}
        s.owner.tick(active,1,2);
        for(int i=0;i<48;i++)eq(s.owner.residentKinTarget(id(100+i),false),absent.contains(i)?null:id(200+i));
        s.owner.flush(1,()->{});
        Collections.shuffle(order,new Random(17));
        for(int n:order)if(!absent.contains(n)){s.owner.unload(parents.get(n));absent.add(n);}
        for(int t=2;t<=4;t++)s.owner.tick(active,t,2);
        for(int i=0;i<48;i++)eq(s.owner.residentKinTarget(id(100+i),false),null);
        for(int n:order)s.owner.activate(parents.get(n));
        for(int t=5;t<=7;t++)s.owner.tick(active,t,2);
        for(int i=0;i<48;i++)eq(s.owner.residentKinTarget(id(100+i),false),id(200+i));
        System.out.println("144 live lookups after 66 unloads, 66 physical reloads and primitive hash growth/cluster deletion");
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("resident-kin");
        try{
            if(args.length>0){
                // Baseline behavior witness without the new diagnostic accessor.
                var s=scene(root,List.of(row(1,"cow",at(16,64,.5),0,600,false),row(2,"cow",at(15,64,.5),0,600,true),row(3,"cow",at(18,64,.5),0,600,true)));
                s.owner.tick(List.of(new ChunkPos(1,0)),1,2);
                var actor=s.owner.mobViews().stream().filter(m->m.uuid().equals(id(1))).findFirst().orElseThrow();
                eq(actor.yaw(),90F);return;
            }
            for(boolean p:List.of(false,true))for(int axis=0;axis<3;axis++)tie(root.resolve("tie-"+p+"-"+axis),p,axis);
            boxes(root.resolve("boxes"));moves(root.resolve("moves"));churn(root.resolve("churn"));
            System.out.println("actual goal acquisition: native x/z/y packed order and section arrival ties; non-ticking/full vs hidden, box reach, movement+unload, held identity");
        }finally{try(var files=Files.walk(root)){for(var p:files.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
