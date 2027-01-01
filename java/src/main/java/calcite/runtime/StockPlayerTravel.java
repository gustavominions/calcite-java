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
 * do_tick snap, for a current isolated held standing clear air or
 * ordinary stone support path. A due stone STEP is a real owner receipt.
 * Player position packets remain the sole client motion authority. */
final class StockPlayerTravel {
    static boolean empty(StockPlayInventoryOwner inventory){
        var inv=inventory.inventory();
        for(int i=0;i<PlayerInventory.MENU_SLOTS;i++)if(inv.menuSlot(i)!=null)return false;
        for(var slot:PlayerInventory.Equipment.values())if(inv.worn(slot)!=null)return false;
        return true;
    }
    private static final int STONE=calcite.world.VanillaWorldRegistries.v26_4_1().blockStates()
            .decode(new calcite.wire.NbtCodec.StringTag("minecraft:stone"));
    record Step(Vec3 at,int entity){}
    record Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
                  BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView,Consumer<Step> step){
        Source(AuthoritativeMovement motion,TicketedStockLevel level,LiveItemEntities items,
               BlockRaycast.Border border,Consumer<AuthoritativeMovement.Snapshot> localView){
            this(motion,level,items,border,localView,null);
        }
        Source{Objects.requireNonNull(motion);Objects.requireNonNull(level);Objects.requireNonNull(items);
            Objects.requireNonNull(border);Objects.requireNonNull(localView);}
        Turn begin(int entity,AuthoritativeMovement.Snapshot snapshot,TicketedStockLevel actual)throws java.io.IOException{
            if(level!=actual||!motion.snapshot().equals(snapshot)||!level.stockDryPlayerTravelReady(entity,snapshot))return null;
            var wanted=motion.heldDryServerVector();if(wanted==null)return null;
            boolean ground=snapshot.physics().onGround();
            var feet=snapshot.position();
            if(ground&&(feet.y()!=Math.floor(feet.y())||wanted.y()>0))return null;
            var shell=LiveItemEntities.dryCarryShell(snapshot.box().sweep(wanted.x(),wanted.y(),wanted.z()));
            var column=ChunkPos.containing(snapshot.position().x(),snapshot.position().z());
            if(!ChunkPos.containing(shell.minX(),shell.minZ()).equals(column)
                    ||!ChunkPos.containing(shell.maxX(),shell.maxZ()).equals(column)||!border.contains(shell)
                    ||!items.stockPlayerAirTravelEmpty(snapshot.box(),wanted))return null;
            long publication=level.fullResidencyOrder(column);
            var held=level.editable(column).orElse(null);
            if(held==null||publication==0)return null;
            var world=held.world();
            int y0=floor(shell.minY()),y1=floor(shell.maxY());
            if(y0<world.minY()||y1>=world.maxYExclusive())return null;
            // Actual held neutral stone from the verified floor down,
            // standard air above it (or all-air when airborne). No
            // friction-class guessing from a solid block ID or cached view.
            for(int z=floor(shell.minZ());z<=floor(shell.maxZ());z++)
                for(int y=y0;y<=y1;y++)for(int x=floor(shell.minX());x<=floor(shell.maxX());x++)
                    if(world.block(x&15,y,z&15)!=(ground&&y<feet.y()?STONE:0))return null;
            var support=snapshot.physics().supportingBlock();
            if(ground&&support!=null&&(support.y()!=feet.y()-1||support.chunk().pack()!=column.pack()
                    ||world.block(support.x()&15,support.y(),support.z()&15)!=STONE||support.x()<floor(shell.minX())||support.x()>floor(shell.maxX())
                    ||support.z()<floor(shell.minZ())||support.z()>floor(shell.maxZ())))return null;
            var body=motion.prepareHeldDryServerTravel(ground);
            if(body==null)return null;
            if(body.stepped()&&(step==null||!items.stockPlayerStepEmpty(body.end()))){body.close();return null;}
            // Friction/climb, actual collision/effect, and standing read
            // precede the native STEP event. Its full radius getChunkNow
            // walk is x then z; the subsequent slow/stepOn read restores
            // the current column after that walk evicts its cache entry.
            var reads=new NativeResidentChunkReads.Plan(k->level.fullResidencyOrder(ChunkPos.unpack(k)));
            var at=new BlockPos(floor(feet.x()),floor(feet.y()),floor(feet.z()));reads.load(at);
            if(body.stepped()){
                int x=floor(body.end().x()),z=floor(body.end().z());
                for(int cx=(x-16)>>4;cx<=(x+16)>>4;cx++)for(int cz=(z-16)>>4;cz<=(z+16)>>4;cz++)
                    reads.peek(new BlockPos(cx<<4,0,cz<<4));
                reads.load(at);
            }
            if(level.fullResidencyOrder(column)!=publication||!level.acceptResidentReads(reads)){body.close();return null;}
            body.bodyBack();
            var turn=new Turn(this,body,entity);
            try{
                if(!snapshot.position().equals(motion.snapshot().position()))turn.publishView();
                // The actual source has no listeners, no packet to self,
                // but the level sound seed and ordered STEP cache receipts
                // are consumed before the independent inside owner.
                if(body.stepped())step.accept(new Step(body.end(),entity));
                return turn;
            }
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
