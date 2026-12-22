package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.Vec3;
import calcite.runtime.RegionActors.*;
import calcite.world.ChunkPos;
import java.util.*;
import java.util.function.Consumer;

public final class RegionEntityReadTest {
    private static final class Local implements Contents<Void>{
        final Map<Integer,LiveResidentMobs> levels=new HashMap<>();
        public List<Handoff<Void>> strays(long self,RegionLayout.Snapshot layout){return List.of();}
        public void adopt(Void value,long from){throw new AssertionError();}
        public EntityRead entityRead(int dim,int id){
            var level=levels.get(dim);return level==null?null:level.entityRead(dim,id);
        }
        public EntityRead entityRead(int dim,UUID uuid){
            var level=levels.get(dim);return level==null?null:level.entityRead(dim,uuid);
        }
        public void copyEntityReads(Consumer<EntityRead> sink){
            levels.forEach((dim,mobs)->mobs.copyEntityReads(dim,sink));
        }
        void add(int dim,int id,double x){add(dim,id,new UUID(dim,id),x);}
        void add(int dim,int id,UUID uuid,double x){
            var level=levels.computeIfAbsent(dim,k->new LiveResidentMobs(null,()->-1,()->null,new HashSet<>()));
            level.spawn(new LiveResidentMobs.Spawn(id,uuid,"minecraft:cow",new Vec3(x,64.99,.5),
                    0,0,false,null,true));
        }
    }
    private static void eq(Object a,Object b){
        if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);
    }
    private static void denied(Runnable op){
        try{op.run();throw new AssertionError("unexpected read outside world turn");}
        catch(IllegalStateException expected){}
    }
    private static void replay(int workers){
        var placement=new RegionScheduler.Placement(List.of(new RegionLayout.Player(1,0,0,0,3,0),
                new RegionLayout.Player(2,0,50,0,3,1)),List.of());
        class Tick implements Work<Local,Void,Void>{
            int tick;
            Actor<Local,Void,Void> escaped;
            public void packets(Actor<Local,Void,Void> a){
                denied(()->a.entityRead(0,10));denied(()->a.entityRead(0,new UUID(0,10)));
            }
            public void global(List<RegionScheduler.Escalation<Void>> cmd,RegionLayout.Snapshot map){}
            public void global(List<RegionScheduler.Escalation<Void>> cmd,RegionLayout.Snapshot map,
                               Coordinator<Local,Void,Void> owners){
                if(tick!=1)return;
                var west=owners.contents(map.regionOfPlayer(1));var east=owners.contents(map.regionOfPlayer(2));
                west.add(0,10,.5);
                east.add(0,20,800.5);
                east.add(1,10,800.5);
            }
            public void world(Actor<Local,Void,Void> a){
                if(tick==0)return;
                var map=a.ownership();boolean west=map.regionOfPlayer(1)==a.id(),east=map.regionOfPlayer(2)==a.id();
                if(tick==1){
                    if(west){
                        var mobs=a.contents().levels.get(0);
                        mobs.pushUp(new BlockPos(0,64,0));
                        mobs.damage(mobs.planStrike(mobs.target(10).orElseThrow(),4,LiveResidentMobs.HitKind.ORDINARY),new Vec3(0,64,0));
                        a.contents().add(0,11,.5);
                        escaped=a;
                    }
                    if(east){
                        a.contents().levels.get(0).unload(new ChunkPos(50,0));
                        a.contents().add(0,21,new UUID(0,20),801.5);
                        var other=a.contents().levels.get(1);
                        other.damage(other.planStrike(other.target(10).orElseThrow(),12,LiveResidentMobs.HitKind.ORDINARY),new Vec3(800,64,0));
                    }
                }
                boolean after=tick==2;
                var cow=a.entityRead(0,10).orElseThrow();
                eq(cow.health(),west||after?6f:10f);
                eq(cow.position().y(),west||after?65.0:64.99);
                eq(a.entityRead(0,11).isPresent(),west||after);
                eq(a.entityRead(0,20).isPresent(),!east&&!after);
                var other=a.entityRead(1,10).orElseThrow();
                eq(other.uuid(),new UUID(1,10));
                eq(other.health(),east||after?0f:10f);
                eq(a.entityRead(2,10),Optional.empty());
                for(int id:List.of(10,11))eq(a.entityRead(0,new UUID(0,id)),a.entityRead(0,id));
                var replaced=a.entityRead(0,new UUID(0,20)).orElseThrow();
                eq(replaced.id(),east||after?21:20);
                eq(replaced.position().x(),east||after?801.5:800.5);
                eq(a.entityRead(1,new UUID(1,10)),Optional.of(other));
                eq(a.entityRead(0,new UUID(1,10)),Optional.empty());
            }
            public RegionScheduler.Placement barrier(){return placement;}
        }
        var tick=new Tick();
        try(var actors=new RegionActors<Local,Void,Void>(workers,Local::new)){
            for(tick.tick=0;tick.tick<=2;tick.tick++){
                actors.tick(tick);
                if(tick.escaped!=null)denied(()->tick.escaped.entityRead(0,10));
            }
        }
    }
    public static void main(String[] args){replay(1);replay(4);}
}
