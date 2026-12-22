package calcite.runtime;

import calcite.game.*;
import calcite.game.AuthoritativeMovement.*;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class ResidentListedDespawnTest {
    private static final ChunkPos LISTED=new ChunkPos(0,0),OTHER=new ChunkPos(1,0);
    private static final Vec3 ZERO=new Vec3(0,0,0);
    private static final class World implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos p){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){throw new AssertionError("non-ticking travel");}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb b){return List.of();}
    }
    private static void equal(Object got,Object want){
        if(!Objects.equals(got,want))throw new AssertionError(got+" != "+want);
    }
    private static CompoundTag row(String name,int id,int x){
        return new CompoundTag(Map.of("id",new StringTag("minecraft:"+name),"UUID",LiveItemEntities.uuidTag(new UUID(1,id)),
                "Pos",new IntArrayTag(new int[]{x,64,1}),"Motion",new IntArrayTag(new int[]{0,0,0}),
                "NoAI",new ByteTag((byte)1),"Age",new IntTag(-7)));
    }
    private static void player(LiveItemEntities owner,int id,double x,Mode mode){
        var pos=new Vec3(x,64,1);
        var p=new Physics(pos,ZERO,true,false,false,false,null,false);
        var sample=new Snapshot(p,new Angles(0,0),new Profile(mode,Abilities.SURVIVAL,Posture.ON_FOOT,Body.PLAYER),
                pos,pos,ZERO,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(2,id),id,sample);
    }
    private static void listing()throws Exception{
        var dir=Files.createTempDirectory("resident-listed-despawn");
        try{
            var store=new ItemEntityAnvil(dir);
            store.initializeIfAbsent(LISTED,List.of(row("zombie",1,2),row("cow",2,3)),0,()->{});
            store.initializeIfAbsent(OTHER,List.of(row("zombie",3,18)),0,()->{});
            var ids=new AtomicInteger();
            var owner=new LiveItemEntities(new World(),store,ids::incrementAndGet,()->new UUID(3,ids.get()));
            owner.activate(LISTED);owner.activate(OTHER);
            var listed=Map.of(LISTED,1L);
            for(int i=0;i<13;i++)player(owner,i+100,130+i,Mode.CREATIVE);
            owner.tick(List.of(),listed,1,2);
            equal(owner.mobViews().size(),3); // exactly 128 is not beyond the far boundary
            for(int i=0;i<13;i++)player(owner,i+100,131+i,Mode.SURVIVAL);
            player(owner,200,2,Mode.SPECTATOR);
            owner.tick(List.of(),listed,2,2);
            equal(owner.mobViews().stream().map(LiveResidentMobs.View::uuid).toList(),List.of(new UUID(1,2),new UUID(1,3)));
            var nowListed=Map.of(OTHER,2L);
            owner.tick(List.of(),nowListed,3,0); // peaceful, no players
            equal(owner.mobViews().stream().map(LiveResidentMobs.View::uuid).toList(),List.of(new UUID(1,2)));
            owner.flush(3,()->{});
            equal(store.read(LISTED).entities().getFirst().children().get("Age"),new IntTag(-7));
            equal(store.read(OTHER).entities().size(),0);
        }finally{try(var paths=Files.walk(dir)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
    private static int band(double d){return d<1024?0:d==1024?1:d<=16384?2:3;}
    private static void distances(){
        var index=new NaturalMobDistance.PlayerIndex();var rng=new Random(1234);
        for(int round=0;round<400;round++){
            index.clear();var players=new ArrayList<Vec3>();
            double spread=(round%4+1)*16;
            for(int i=0;i<13+round%20;i++){
                var p=new Vec3(rng.nextDouble()*spread,rng.nextDouble()*spread,rng.nextDouble()*spread);
                index.add(p);players.add(p);
            }
            index.sort();
            for(int i=0;i<30;i++){
                var q=new Vec3(rng.nextDouble()*200-50,rng.nextDouble()*200-50,rng.nextDouble()*200-50);
                double nearest=players.stream().mapToDouble(p->NaturalMobDistance.squared(p,q.x(),q.y(),q.z())).min().orElseThrow();
                double bound=index.bandDistance(q);equal(band(bound),band(nearest));
                for(boolean removable:new boolean[]{false,true}){
                    var exactRoll=new AtomicInteger();var boundRoll=new AtomicInteger();
                    equal(NaturalMobDistance.check(false,true,false,removable,601,bound,boundRoll::getAndIncrement),
                          NaturalMobDistance.check(false,true,false,removable,601,nearest,exactRoll::getAndIncrement));
                    equal(boundRoll.get(),exactRoll.get());
                }
            }
        }
        for(double x:new double[]{31.999,32,32.001,127.999,128,128.001}){
            index.clear();index.add(new Vec3(x,0,0));index.add(new Vec3(170,0,0));index.sort();
            equal(band(index.bandDistance(ZERO)),band(x*x));
        }
    }
    public static void main(String[] args)throws Exception{distances();listing();}
}
