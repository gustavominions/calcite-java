package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.BlockRaycast;
import calcite.game.PlayerPose;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import calcite.wire.NbtCodec.StringTag;
import java.util.Optional;
import java.util.function.Predicate;

/** Checked same-current-owner, standing, dry stone-floor subset of native move_by. */
final class StockLocalRelativeMove {
    private static final int STONE=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private StockLocalRelativeMove(){}

    static Optional<Vec3> prepare(AuthoritativeMovement.Snapshot s,Vec3 by,ChunkPos center,
                                 TicketedStockLevel level,Predicate<ChunkPos> sent,BlockRaycast.Border border,Predicate<Aabb> peers){
        if(by==null||!finite(by)||!s.loaded()||s.awaitingTeleport()||s.floating()||s.floatingTicks()!=0
                ||!s.physics().onGround()||!finite(s.knownMovement())||s.knownMovement().y()!=0
                ||!s.profile().posture().equals(AuthoritativeMovement.Posture.ON_FOOT))return Optional.empty();
        var p=s.profile();var b=p.body();
        if(!b.alive()||b.pose()!=PlayerPose.STANDING||b.scale()!=1F||b.noPhysics()||b.gliding()||b.spinning()
                ||b.levitation()||b.impulseGrace()!=0||p.abilities().flying()
                ||p.mode()!=AuthoritativeMovement.Mode.SURVIVAL&&p.mode()!=AuthoritativeMovement.Mode.CREATIVE)return Optional.empty();
        var here=s.position();
        if(!finite(here)||here.y()!=Math.floor(here.y())||!center.equals(ChunkPos.containing(here.x(),here.z()))
                ||!sent.test(center)||!level.fullResident(center))return Optional.empty();
        // Native moved_by adds the requested distance to the current
        // owner, and perform_teleport subtracts that owner again for its
        // packet. Do not use the requested raw double for the wire.
        var there=new Vec3(here.x()+by.x(),here.y()+by.y(),here.z()+by.z());
        if(!finite(there)||there.y()!=Math.floor(there.y())||there.equals(here)||there.x()<-30_000_000||there.x()>=30_000_000
                ||there.z()<-30_000_000||there.z()>=30_000_000||there.y()<-20_000_000||there.y()>=20_000_000)return Optional.empty();
        var destination=ChunkPos.containing(there.x(),there.z());
        if(!destination.equals(center)&&by.y()!=0)return Optional.empty();
        var end=b.pose().box(there,b.scale());
        if(!ordinaryGround(level,sent,s.box(),border)||!ordinaryGround(level,sent,end,border)||!peers.test(end))return Optional.empty();
        return Optional.of(new Vec3(there.x()-here.x(),there.y()-here.y(),there.z()-here.z()));
    }

    private static boolean ordinaryGround(TicketedStockLevel level,Predicate<ChunkPos> sent,Aabb box,BlockRaycast.Border border){
        if(box.minX()<border.west()||box.maxX()>border.east()||box.minZ()<border.north()||box.maxZ()>border.south())return false;
        int x0=(int)Math.floor(box.minX()),x1=(int)Math.floor(Math.nextDown(box.maxX()));
        int z0=(int)Math.floor(box.minZ()),z1=(int)Math.floor(Math.nextDown(box.maxZ()));
        int y0=(int)Math.floor(box.minY()),y1=(int)Math.floor(Math.nextDown(box.maxY()));
        for(int x=x0>>4;x<=x1>>4;x++)for(int z=z0>>4;z<=z1>>4;z++){
            var held=new ChunkPos(x,z);
            if(!sent.test(held)||!level.fullResident(held))return false;
        }
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            if(level.block(new BlockPos(x,y0-1,z)).orElse(-1)!=STONE)return false;
            for(int y=y0;y<=y1;y++)if(level.block(new BlockPos(x,y,z)).orElse(-1)!=0)return false;
        }
        return true;
    }

    private static boolean finite(Vec3 v){return Double.isFinite(v.x())&&Double.isFinite(v.y())&&Double.isFinite(v.z());}
}
