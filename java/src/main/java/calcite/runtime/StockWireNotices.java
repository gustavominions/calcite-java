package calcite.runtime;

import calcite.game.BlockPos;

/** DefaultRedstoneWireEvaluator's seven update centers, in native
 * Java BlockPos HashSet bucket order, with the exact wire origin. */
final class StockWireNotices {
    private StockWireNotices(){}
    @FunctionalInterface interface Notice {void at(BlockPos center,BlockPos origin);}
    private static int bucket(BlockPos p){
        int h=(p.y()+p.z()*31)*31+p.x();
        return (h^(h>>>16))&15;
    }
    static void around(BlockPos pos,Notice out){
        var below=pos.offset(0,-1,0);var above=pos.offset(0,1,0);
        var north=pos.offset(0,0,-1);var south=pos.offset(0,0,1);
        var west=pos.offset(-1,0,0);var east=pos.offset(1,0,0);
        int b0=bucket(pos),b1=bucket(below),b2=bucket(above),b3=bucket(north),b4=bucket(south),b5=bucket(west),b6=bucket(east);
        for(int b=0;b<16;b++){
            if(b0==b)out.at(pos,null);
            if(b1==b)out.at(below,pos);
            if(b2==b)out.at(above,pos);
            if(b3==b)out.at(north,pos);
            if(b4==b)out.at(south,pos);
            if(b5==b)out.at(west,pos);
            if(b6==b)out.at(east,pos);
        }
    }
}
