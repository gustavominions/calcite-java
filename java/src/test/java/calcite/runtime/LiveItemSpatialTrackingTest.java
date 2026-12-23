package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BodyKinematics;
import calcite.game.ExperienceOrb;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.ChunkPos;
import calcite.world.ItemEntityAnvil;
import calcite.world.StockItemData;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;

public final class LiveItemSpatialTrackingTest {
    static final Vec3 ZERO=new Vec3(0,0,0);
    static final Vec3 VIEW=new Vec3(0,64,0);
    static final ChunkPos ONE=new ChunkPos(0,0),TWO=new ChunkPos(1,0),NEG=new ChunkPos(-1,0);
    static final Stack APPLE=new Stack(StockItemData.id("minecraft:apple"),1,List.of());
    static final Stack STONE=new Stack(StockItemData.id("minecraft:stone"),1,List.of());

    public static void main(String[] args)throws Exception{
        var path=Files.createTempDirectory("calcite-item-spatial");
        try{
            var ids=new AtomicInteger();
            var level=new Level();
            var storage=new ItemEntityAnvil(path);
            var owner=new LiveItemEntities(level,storage,ids::incrementAndGet,()->new UUID(7,ids.get()));
            for(int i=0;i<250;i++)owner.drop(null,STONE,new Vec3(1000+i*16,64,-1024),ZERO,10).orElseThrow();
            var moving=owner.drop(null,APPLE,new Vec3(15.9,64,1),new Vec3(.6,0,0),10).orElseThrow();
            var across=owner.drop(null,STONE,new Vec3(17.0,64,8),ZERO,10).orElseThrow();
            var negative=owner.drop(null,STONE,new Vec3(-.01,64,1),new Vec3(.3,0,0),10).orElseThrow();
            owner.drop(null,STONE,new Vec3(64,64,0),ZERO,10).orElseThrow();
            owner.drop(null,STONE,new Vec3(-64,64,0),ZERO,10).orElseThrow();
            owner.drop(null,STONE,new Vec3(64.01,64,0),ZERO,10).orElseThrow();
            owner.drop(null,STONE,new Vec3(40,64,60),ZERO,10).orElseThrow();
            Predicate<ChunkPos> all=c->true, selected=c->!c.equals(TWO);
            var reference=new LiveItemTracker(1,64);
            var actual=new LiveItemTracker(1,64);
            compare(owner,VIEW,all,reference,actual);
            if(owner.visibleViews(VIEW,64,all).size()!=5)throw new AssertionError("horizontal range");
            compare(owner,VIEW,selected,reference,actual);
            owner.tick(List.of(ONE,NEG,TWO),1,2);
            if(!owner.visibleViews(VIEW,64,c->c.equals(TWO)).stream().map(LiveItemEntities.View::uuid).toList()
                    .equals(List.of(moving.uuid(),across.uuid())))throw new AssertionError("movement disturbed admission order");
            compare(owner,VIEW,all,reference,actual);
            compare(owner,new Vec3(1000,64,-1024),all,reference,actual);
            compare(owner,VIEW,all,reference,actual);

            // The original item metadata count must survive a partial pickup in the cached view.
            var pickupAt=new Vec3(3,80,3);
            var dropped=owner.drop(null,new Stack(APPLE.item(),2,List.of()),pickupAt,ZERO,0).orElseThrow();
            compare(owner,VIEW,all,reference,actual);
            var inv=new PlayerInventory<Stack>();
            for(int slot=0;slot<PlayerInventory.SLOTS;slot++)inv.setSlot(slot,0,new Stack(STONE.item(),64,List.of()));
            inv.setSlot(0,0,new Stack(APPLE.item(),63,List.of()));
            var contact=new Aabb(2,79,2,4,81,4);
            if(owner.pickup(new UUID(3,5),8,contact,inv,0)!=1)throw new AssertionError("partial pickup");
            var partial=owner.visibleViews(VIEW,64,all).stream().filter(v->v.uuid().equals(dropped.uuid())).findFirst().orElseThrow();
            if(partial.stack().count()!=1||partial.trackedStack().count()!=2)throw new AssertionError("stale or replaced cached count");
            compare(owner,VIEW,all,reference,actual);
            inv.setSlot(1,0,null);
            if(owner.pickup(new UUID(3,5),8,contact,inv,0)!=1)throw new AssertionError("final pickup");
            compare(owner,VIEW,all,reference,actual);

            // Unload/reopen the actual Anvil column and verify column row ordering and new pairing.
            owner.flush(2,()->{});
            var rows=storage.read(TWO).entities();
            if(!rows.stream().map(row->LiveItemEntities.uuid(row.children().get("UUID"))).toList()
                    .equals(List.of(moving.uuid(),across.uuid())))throw new AssertionError("saved row order");
            owner.unload(TWO);
            compare(owner,VIEW,all,reference,actual);
            owner.activate(TWO);
            compare(owner,VIEW,all,reference,actual);
            if(owner.visibleViews(VIEW,64,c->c.equals(TWO)).size()!=2)throw new AssertionError("missing reloaded items");

            // Both query paths must agree for negative chunks, exact inclusive radius, unloaded
            // columns, near edges and a deliberately huge bounded-scan fallback.
            var random=new java.util.Random(1569);
            int checks=0;
            for(int i=0;i<300;i++){
                var v=new Vec3(random.nextInt(2200)-100,64,random.nextInt(1300)-1100);
                double radius=i%13==0?1e9:1+random.nextInt(160);
                Predicate<ChunkPos> sent=c->(c.x()&3)!=1;
                var expect=owner.views().stream().filter(w->visible(w.position(),v,radius)&&sent.test(ChunkPos.containing(w.position().x(),w.position().z()))).toList();
                if(!expect.equals(owner.visibleViews(v,radius,sent)))throw new AssertionError("query mismatch "+i);
                checks++;
            }
            System.out.println("item visibility: "+checks+" exact ordered queries, exact tracker packet transitions, partial pickup and real Anvil reopen");
        }finally{
            try(var paths=Files.walk(path)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
    }
    private static boolean visible(Vec3 p,Vec3 viewer,double radius){
        double dx=p.x()-viewer.x(),dz=p.z()-viewer.z();
        return dx*dx+dz*dz<=radius*radius;
    }
    private static void compare(LiveItemEntities owner,Vec3 viewer,Predicate<ChunkPos> sent,LiveItemTracker reference,LiveItemTracker actual)throws Exception{
        var a=reference.refresh(owner.views(),owner.pickups(),viewer,sent);
        var b=actual.refresh(owner,viewer,sent,Map.of());
        if(a.size()!=b.size())throw new AssertionError("packet count "+a.size()+" != "+b.size());
        for(int i=0;i<a.size();i++)if(!Arrays.equals(a.get(i),b.get(i)))throw new AssertionError("packet order "+i);
    }
    static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos pos){return true;}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(new Vec3(p.x()+v.x(),p.y(),p.z()+v.z()),new Vec3(v.x(),0,v.z()),true);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
}
