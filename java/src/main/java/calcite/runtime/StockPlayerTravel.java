package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.game.BlockRaycast;
import calcite.game.PlayerInventory;
import calcite.game.Vec3;
import calcite.world.ChunkPos;
import java.util.Objects;
import java.util.function.Consumer;

/** Native ordinary player body_of -> body_back -> moved_from -> inside ->
 * do_tick snap, for a current isolated, held, standing dry vertical path.
 * Player position packets remain the sole client motion authority. */
final class StockPlayerTravel {
    static boolean empty(StockPlayInventoryOwner inventory){
        var inv=inventory.inventory();
        for(int i=0;i<PlayerInventory.MENU_SLOTS;i++)if(inv.menuSlot(i)!=null)return false;
        for(var slot:PlayerInventory.Equipment.values())if(inv.worn(slot)!=null)return false;
        return true;
    }
    record Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
                  BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView){
        Source{Objects.requireNonNull(motion);Objects.requireNonNull(level);Objects.requireNonNull(items);
            Objects.requireNonNull(border);Objects.requireNonNull(localView);}
        Turn begin(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual)throws java.io.IOException{
            if(level!=actual||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot))return null;
            var v=snapshot.physics().velocity();
            if(snapshot.physics().onGround()||v.x()!=0||v.z()!=0||!Double.isFinite(v.y())||Math.abs(v.y())>=1||
                    snapshot.profile().body().pose()!=calcite.game.PlayerPose.STANDING)return null;
            double vy=Math.abs(v.y())<.003?0:v.y();var wanted=new Vec3(0,vy,0);
            var shell=LiveItemEntities.dryCarryShell(snapshot.box().sweep(0,vy,0));
            var column=ChunkPos.containing(snapshot.position().x(),snapshot.position().z());
            if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(column)
                    ||!ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(column)||!border.contains(shell)
                    ||!items.stockPlayerAirTravelEmpty(snapshot.box(),wanted))return null;
            var held=level.editable(column).orElse(null);
            if(held==null)return null;
            var world=held.world();
            int y0=floor(shell.minY()),y1=floor(shell.maxY());
            if(y0<world.minY()||y1>=world.maxYExclusive())return null;
            // The complete native collision/inside/eye/slow block shell is
            // physically held standard air, including wide shapes' reach.
            for(int z=floor(shell.minZ());z<=floor(shell.maxZ());z++)
                for(int y=y0;y<=y1;y++)for(int x=floor(shell.minX());x<=floor(shell.maxX());x++)
                    if(level.block(new BlockPos(x,y,z)).orElse(-1)!=0)return null;
            var body=motion.prepareHeldDryServerTravel();
            if(body==null)return null;
            // All native air-path full requests (climb, collision,
            // standing effect, slowdown) belong to exactly this key.
            // The actual inside collector later accepts its own plan.
            var reads=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
            reads.load(new BlockPos(floor(snapshot.position().x()),floor(snapshot.position().y()),floor(snapshot.position().z())));
            if(!level.acceptResidentReads(reads)){body.close();return null;}
            body.bodyBack();
            var turn=new Turn(this,body,entity);
            try{if(!snapshot.position().equals(motion.snapshot().position()))turn.publishView();return turn;}
            catch(RuntimeException failure){turn.close();throw failure;}
        }
    }
    static final class Turn implements AutoCloseable{
        private final Source source;
        private final AuthoritativeMovement.DryServerTravel body;
        private final int entity;
        private boolean closed;
        Turn(Source source,AuthoritativeMovement.DryServerTravel body,int entity){this.source=source;this.body=body;this.entity=entity;}
        AuthoritativeMovement.Snapshot snapshot(){return source.motion.snapshot();}
        private void publishView(){
            var state=snapshot();source.level.moved(entity,state);source.localView.accept(state);
        }
        @Override public void close(){
            if(closed)throw new IllegalStateException("player travel already returned");
            closed=true;var was=snapshot().position();body.close();
            if(!was.equals(snapshot().position()))publishView();
        }
    }
    private static int floor(double x){return (int)Math.floor(x);}
}
