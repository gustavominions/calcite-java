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

/** Checked same-current-owner standing stock move_by, neutral air/stone only. */
final class StockLocalRelativeMove {
    private static final int STONE=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:stone"));
    private StockLocalRelativeMove(){}

    static Optional<Vec3> prepare(AuthoritativeMovement.Snapshot s,Vec3 by,ChunkPos center,
                                 TicketedStockLevel level,Predicate<ChunkPos> sent,BlockRaycast.Border border,Predicate<Aabb> peers){
        if(by==null||!finite(by)||!s.loaded()||s.awaitingTeleport()||s.floating()||s.floatingTicks()!=0
                ||!finite(s.knownMovement())
                ||!s.profile().posture().equals(AuthoritativeMovement.Posture.ON_FOOT))return Optional.empty();
        var p=s.profile();var b=p.body();
        if(!b.alive()||b.pose()!=PlayerPose.STANDING||b.scale()!=1F||b.noPhysics()||b.gliding()||b.spinning()
                ||b.levitation()||b.impulseGrace()!=0
                ||p.abilities().flying()&&(p.mode()!=AuthoritativeMovement.Mode.CREATIVE||!p.abilities().mayFly())
                ||p.mode()!=AuthoritativeMovement.Mode.SURVIVAL&&p.mode()!=AuthoritativeMovement.Mode.CREATIVE)return Optional.empty();
        var here=s.position();
        if(!finite(here)||!center.equals(ChunkPos.containing(here.x(),here.z()))
                ||!sent.test(center)||!level.fullResident(center))return Optional.empty();
        // Native moved_by adds the requested distance to the current
        // owner, and perform_teleport subtracts that owner again for its
        // packet. Do not use the requested raw double for the wire.
        var there=new Vec3(here.x()+by.x(),here.y()+by.y(),here.z()+by.z());
        if(!finite(there)||there.equals(here)||there.x()<-30_000_000||there.x()>=30_000_000
                ||there.z()<-30_000_000||there.z()>=30_000_000||there.y()<-20_000_000||there.y()>=20_000_000)return Optional.empty();
        var end=b.pose().box(there,b.scale());
        // The body's current grounded claim needs a real floor unless the
        // already-authorized creative flight owner is active. An airborne
        // body and its destination still need an entirely proved neutral
        // volume, not merely absence of a known solid block.
        boolean requireFloor=s.physics().onGround()&&!p.abilities().flying();
        if(!ordinarySpace(level,sent,s.box(),border,requireFloor)||!ordinarySpace(level,sent,end,border,false)||!peers.test(end))return Optional.empty();
        return Optional.of(new Vec3(there.x()-here.x(),there.y()-here.y(),there.z()-here.z()));
    }

    private static boolean ordinarySpace(TicketedStockLevel level,Predicate<ChunkPos> sent,Aabb box,BlockRaycast.Border border,boolean requireFloor){
        if(box.minX()<border.west()||box.maxX()>border.east()||box.minZ()<border.north()||box.maxZ()>border.south())return false;
        int x0=(int)Math.floor(box.minX()),x1=(int)Math.floor(Math.nextDown(box.maxX()));
        int z0=(int)Math.floor(box.minZ()),z1=(int)Math.floor(Math.nextDown(box.maxZ()));
        int y0=(int)Math.floor(box.minY()),y1=(int)Math.floor(Math.nextDown(box.maxY()));
        for(int x=x0>>4;x<=x1>>4;x++)for(int z=z0>>4;z<=z1>>4;z++){
            var held=new ChunkPos(x,z);
            if(!sent.test(held)||!level.fullResident(held))return false;
        }
        if(requireFloor&&box.minY()!=Math.floor(box.minY()))return false;
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++){
            int below=level.block(new BlockPos(x,y0-1,z)).orElse(-1);
            if(requireFloor?below!=STONE:below!=STONE&&below!=0)return false;
            for(int y=y0;y<=y1;y++)if(level.block(new BlockPos(x,y,z)).orElse(-1)!=0)return false;
        }
        return true;
    }

    private static boolean finite(Vec3 v){return Double.isFinite(v.x())&&Double.isFinite(v.y())&&Double.isFinite(v.z());}
}
