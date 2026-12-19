package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.Vec3;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayCombatPackets;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

/** One player's consumption of the dimension's firework burst events. */
final class LiveFireworkDamage {
    private LiveItemEntities source;
    private long last;
    void bind(LiveItemEntities items){
        source=items;last=0;
        if(items!=null)for(var e:items.fireworkEvents())last=Math.max(last,e.serial());
    }
    List<byte[]> tick(LiveItemEntities items,AuthoritativeMovement.Snapshot player,TicketedStockLevel level,
            MovementShapeCatalog shapes,PinnedVanillaRegistrySnapshot registries,StockPlayVitals vitals,
            StockPlayInventoryOwner inventory,int entity,boolean canDie,java.util.function.Consumer<byte[]> tracked)throws IOException {
        if(source!=items){bind(items);return List.of();}
        var out=new ArrayList<byte[]>();
        for(var e:items.fireworkEvents()){
            if(e.serial()<=last)continue;
            last=e.serial();
            var mode=player.profile().mode();
            if(!e.burst()||e.explosions()==0||!player.loaded()||player.awaitingTeleport()
                    ||!player.profile().body().alive()||vitals.health()<=0
                    ||mode==AuthoritativeMovement.Mode.CREATIVE||mode==AuthoritativeMovement.Mode.SPECTATOR)continue;
            var p=player.position();var at=e.position();
            double dx=at.x()-p.x(),dy=at.y()-p.y(),dz=at.z()-p.z();
            double distance=Math.sqrt(dx*dx+dy*dy+dz*dz);
            if(distance>=5)continue;
            var body=player.profile().body();
            double height=body.pose().height(body.scale());
            if(!clear(at,p,level,shapes)&&!clear(at,new Vec3(p.x(),p.y()+height*.5,p.z()),level,shapes))continue;
            float damage=(float)((5+2*e.explosions())*Math.sqrt((5-distance)/5));
            var hit=vitals.hit(damage,inventory,canDie);
            if(!hit.accepted())continue;
            int type=registries.networkId("minecraft:damage_type","minecraft:fireworks").orElseThrow(
                    ()->new IOException("missing fireworks damage type"));
            var event=new PlayCombatPackets.Damage(entity,type,OptionalInt.empty(),OptionalInt.of(e.entity()),
                    Optional.of(new PlayCombatPackets.Position(at.x(),at.y(),at.z()))).encode();
            out.add(event);
            if(hit.full()){
                tracked.accept(event);
                out.add(new PlayCombatPackets.HurtAnimation(entity,0).encode());
            }
            out.add(vitals.healthPacket());
        }
        return List.copyOf(out);
    }
    /** Conservative collider ray. Unavailable terrain blocks the ray. */
    private static boolean clear(Vec3 a,Vec3 b,TicketedStockLevel level,MovementShapeCatalog shapes){
        int minX=(int)Math.floor(Math.min(a.x(),b.x())),maxX=(int)Math.floor(Math.max(a.x(),b.x()));
        int minY=(int)Math.floor(Math.min(a.y(),b.y())),maxY=(int)Math.floor(Math.max(a.y(),b.y()));
        int minZ=(int)Math.floor(Math.min(a.z(),b.z())),maxZ=(int)Math.floor(Math.max(a.z(),b.z()));
        for(int y=minY;y<=maxY;y++)for(int z=minZ;z<=maxZ;z++)for(int x=minX;x<=maxX;x++){
            var state=level.block(new BlockPos(x,y,z));if(state.isEmpty())return false;
            for(var box:shapes.byState(state.getAsInt()).move(x,y,z).boxes())if(intersects(a,b,box))return false;
        }
        return true;
    }
    private static boolean intersects(Vec3 a,Vec3 b,Aabb box){
        double[] start={a.x(),a.y(),a.z()},end={b.x(),b.y(),b.z()};
        double near=0,far=1;
        for(int i=0;i<3;i++){
            double d=end[i]-start[i],lo=box.lo(i),hi=box.hi(i);
            if(Math.abs(d)<1e-9){if(start[i]<lo||start[i]>hi)return false;continue;}
            double t1=(lo-start[i])/d,t2=(hi-start[i])/d;
            near=Math.max(near,Math.min(t1,t2));far=Math.min(far,Math.max(t1,t2));
            if(near>far)return false;
        }
        return far>1e-6&&near<1-1e-6;
    }
}
