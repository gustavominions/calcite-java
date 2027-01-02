package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.game.BlockPos;
import calcite.world.ChunkPos;

/** Native Network.sprint_particle, before player_fluids_now. The
 * caller owns an already proved preceding body, not a reported position.
 * Only the ordinary held floor/water/air shape facts are supplied here. */
record StockPlayerSprintParticle(boolean drawn) {
    private static final StockPlayerSprintParticle NONE=new StockPlayerSprintParticle(false);

    static StockPlayerSprintParticle plan(StockPlayerTravel.Source source,
            AuthoritativeMovement.Snapshot snapshot,boolean priorWet,NativeResidentChunkReads.Plan reads){
        if(!source.motion().stockSprintRequested()||priorWet)return NONE;
        if(source.motion().stockShift()||source.motion().stockSwimPose()||!source.motion().snapshot().equals(snapshot))return null;
        var level=source.level();var feet=snapshot.position();var column=ChunkPos.containing(feet.x(),feet.z());
        var support=snapshot.physics().supportingBlock();
        int below=(int)Math.floor(feet.y()-(double).2F);
        if(support!=null&&support.y()!=below){
            // Native on_pos_of looks at an actual different-height support
            // to decide fence/wall exceptions. Only the certified ordinary
            // unit or dry neutral stone-shape supports are owned.
            if(support.chunk().pack()!=column.pack())return null;
            var old=level.block(support);
            if(old.isEmpty()||!StockPlayerTravel.drawnFloor(old.getAsInt()))return null;
            reads.load(support);
        }
        var at=new BlockPos(support==null?(int)Math.floor(feet.x()):support.x(),below,
                support==null?(int)Math.floor(feet.z()):support.z());
        if(at.chunk().pack()!=column.pack()||level.fullResidencyOrder(column)==0)return null;
        var state=level.block(at);if(state.isEmpty())return null;
        int value=state.getAsInt();
        if(value!=0&&!StockPlayerWaterTravel.water(value)&&!StockPlayerTravel.drawnFloor(value))return null;
        reads.load(at);
        return new StockPlayerSprintParticle(StockPlayerTravel.drawnFloor(value));
    }

    void consume(StockPlayerRandom random){consume((java.util.random.RandomGenerator)random);}
    void consume(java.util.random.RandomGenerator random){
        if(drawn){random.nextDouble();random.nextDouble();}
    }
}
