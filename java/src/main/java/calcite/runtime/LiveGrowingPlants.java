package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.*;
import java.io.IOException;
import java.util.function.IntUnaryOperator;
import java.util.random.RandomGenerator;

/** Live stock growing-plant shape transitions and support rechecks. */
final class LiveGrowingPlants {
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();
    private static final int MAGMA=R.blockStates().decode(new StringTag("minecraft:magma_block"));
    private LiveGrowingPlants(){}
    static boolean handles(int state){return VanillaPlantHeadTick.cell(state)!=null;}
    static boolean water(int state){
        var cell=VanillaPlantHeadTick.cell(state);return cell!=null&&cell.family().water();
    }
    private static Direction grows(VanillaPlantHeadTick.Cell cell){return cell.family().growsUp()?Direction.UP:Direction.DOWN;}
    private static boolean same(VanillaPlantHeadTick.Cell cell,int state){
        var other=VanillaPlantHeadTick.cell(state);return other!=null&&cell.family()==other.family();
    }
    static int survives(int state,BlockPos p,LivePlayWorld world,LiveFluidWorld fluids){
        var cell=VanillaPlantHeadTick.cell(state);
        var dir=grows(cell);
        var attached=dir.opposite().move(p);var support=world.state(attached);
        if(support.isEmpty())return -1;
        int s=support.getAsInt();
        if(cell.family().water()&&s==MAGMA)return 0;
        if(same(cell,s))return 1;
        return fluids.growingPlantSupport(attached,s,dir);
    }
    static void shape(int state,BlockPos p,Direction d,int neighbor,int flags,
                      LivePlayWorld world,LiveFluidWorld fluids,IntUnaryOperator kind)throws IOException{
        var cell=VanillaPlantHeadTick.cell(state);var dir=grows(cell);
        boolean makeBody=false;
        if(d==dir.opposite()){
            int keep=survives(state,p,world,fluids);
            if(keep<0)return;
            if(keep==0)world.scheduleBlock(kind.applyAsInt(state),p,1,0);
            else if(cell.head()){
                var past=world.state(dir.move(p));
                if(past.isEmpty())return;
                makeBody=same(cell,past.getAsInt());
            }
        }
        if(cell.head()){
            if(makeBody||d==dir&&same(cell,neighbor)){
                world.replace(p,VanillaPlantHeadTick.body(cell),flags&2);
                return;
            }
        }else if(d==dir&&!same(cell,neighbor)){
            world.replace(p,VanillaPlantHeadTick.head(cell,fluids.nextInt(25)),flags&2);
            return;
        }
        if(cell.family().water())fluids.scheduleDefault(p,fluids.waterFluid());
    }
    static boolean randomTick(int state,BlockPos pos,TicketedStockLevel level,LivePlayWorld world,
                              RandomGenerator random)throws IOException{
        if(!handles(state))return false;
        var own=level.editable(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(own.isEmpty())return true;
        int min=own.get().world().minY(),max=own.get().world().maxYExclusive();
        for(var edit:VanillaPlantHeadTick.tick(state,new calcite.world.BlockPos(pos.x(),pos.y(),pos.z()),
                p->p.y()<min||p.y()>=max?0:world.state(new BlockPos(p.x(),p.y(),p.z())).orElse(-1),random)){
            var target=edit.pos();world.replace(new BlockPos(target.x(),target.y(),target.z()),edit.state(),edit.flags());
        }
        return true;
    }
}
