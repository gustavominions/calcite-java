package calcite.runtime;

import calcite.game.*;
import calcite.game.FlowingFluid.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

/** Ordered reads by the ordinary resident fall owner when its section predicate requires a walk. */
public final class ResidentMotionReadOrderTest {
    private static final class Trace implements FluidCurrents.Blocks {
        final StringBuilder row=new StringBuilder();
        public int state(BlockPos at){row.append(' ').append(at.x()).append(',').append(at.y()).append(',').append(at.z());return 0;}
        public Liquid fluid(int state){return new Liquid(0,0,false);}
        public int emptyFluid(){return 0;}
        public boolean water(int f){return false;}
        public boolean lava(int f){return false;}
        public boolean loaded(int x,int z,int y){return true;}
        // A fluid elsewhere in a touched section prevents the no-fluid shortcut.
        public boolean hasFluidSections(int x,int z,int lo,int hi){return true;}
        public boolean swimmable(int f){return false;}
        public boolean fluidFlowBlocker(int id){return false;}
        public boolean ice(int id){return false;}
        public boolean sturdy(int id,BlockPos p,Direction face){return false;}
    }
    private static void checkGroup(Trace cells,Vec3 d,String order){
        // Across four chunks and two sections. Each digit encodes x (4), y (2),
        // z (1) bits in the 2x2x2 cell cube. Signs decide starts, not just ties.
        cells.row.setLength(0);
        var body=new Aabb(-.5,63.5,-.5,.5,64.5,.5);
        if(ResidentFallContact.touchesWater(cells,body,d,d))throw new AssertionError();
        var want=new StringBuilder();
        for(int i=0;i<order.length();i++){
            int k=order.charAt(i)-'0';
            want.append(' ').append((k>>2)-1).append(',').append(63+((k>>1)&1)).append(',').append((k&1)-1);
        }
        if(!cells.row.toString().contentEquals(want))throw new AssertionError(d+": "+cells.row+" != "+want);
    }
    public static void main(String[] args)throws Exception{
        var digest=MessageDigest.getInstance("SHA-256");
        var cells=new Trace();
        checkGroup(cells,new Vec3(0,0,0),"04261537");
        checkGroup(cells,new Vec3(0,-0x1p-22,0),"04261537");
        checkGroup(cells,new Vec3(.0625,0,0),"01452367");
        checkGroup(cells,new Vec3(-.0625,0,0),"45016723");
        checkGroup(cells,new Vec3(0,.0625,0),"01452367");
        checkGroup(cells,new Vec3(0,-.0625,0),"23670145");
        checkGroup(cells,new Vec3(0,0,.0625),"04152637");
        checkGroup(cells,new Vec3(0,0,-.0625),"15043726");
        for(int i=0;i<256;i++){
            double x=((i*5)%19-9)/16.0+(i%3-1)*16.0,y=-48+((i*3)%19-9)/16.0,z=((i*7)%17-8)/16.0-(i%3-1)*16.0;
            double dx=i%7==0?0:((i*29)%101-50)/16.0,dy=i%7==0?0:((i*31)%101-50)/16.0,dz=i%7==0?0:((i*37)%101-50)/16.0;
            float w=switch(i%3){case 0->.25F;case 1->.98F;default->2.04F;};
            float h=switch(i%3){case 0->1.4F;case 1->.98F;default->2.04F;};
            var d=new Vec3(dx,dy,dz);double half=w/2F;
            var body=new Aabb(x-half,y,z-half,x+half,y+h,z+half);
            cells.row.setLength(0);cells.row.append(i).append(':');
            if(ResidentFallContact.touchesWater(cells,body,d,d))throw new AssertionError("unexpected fluid");
            String line=cells.row.toString()+"\n";digest.update(line.getBytes(StandardCharsets.US_ASCII));
            if(args.length!=0&&args[0].equals("--emit"))System.out.print(line);
        }
        String hash=HexFormat.of().formatHex(digest.digest());
        if(!hash.equals("44e7da35bbd91e534e6e2cf6616135ca4cd48191857f1567da0d2656cbd31994"))throw new AssertionError(hash);
        if(args.length==0)System.out.println("ResidentMotionReadOrderTest: 8 authored signed corner groups, 256 Java regression traces "+hash);
    }
}
