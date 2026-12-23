package calcite.wire;

import java.util.Arrays;
import java.util.Random;

/** Direct tracking encoders must retain raw float/double bits and packed velocity behavior. */
public final class DirectEntityMotionTest {
    public static void main(String[] args)throws Exception {
        var random=new Random(1558);
        double[] edge={0,-0.0,Double.NaN,Double.longBitsToDouble(0x7ff8000000000001L),Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY,3.051944088384301e-5,Math.nextDown(3.051944088384301e-5),
                -17179869183.0,17179869183.0,1,3,Math.nextUp(3.0)};
        int cases=0;
        for(int i=0;i<10000;i++){
            int id=i<edge.length?Integer.MIN_VALUE+i:random.nextInt();
            double x=i<edge.length?edge[i]:Double.longBitsToDouble(random.nextLong());
            double y=i<edge.length?edge[(i+1)%edge.length]:Double.longBitsToDouble(random.nextLong());
            double z=i<edge.length?edge[(i+2)%edge.length]:Double.longBitsToDouble(random.nextLong());
            float yaw=Float.intBitsToFloat(random.nextInt()),pitch=Float.intBitsToFloat(random.nextInt()),head=Float.intBitsToFloat(random.nextInt());
            boolean flag=(i&1)==0;var v=new PackedVelocity.Vec(x,y,z);
            byte[] slow=PlayEntityPackets.write(new PlayEntityPackets.Sync(id,new PlayEntityPackets.LinearPosition(v),new PlayEntityPackets.Angles(yaw,pitch,head),flag));
            if(!Arrays.equals(slow,PlayEntityPackets.writeLinearSync(id,x,y,z,yaw,pitch,head,flag)))throw new AssertionError("sync "+i);
            for(boolean additive:new boolean[]{false,true}){
                slow=PlayEntityPackets.write(new PlayEntityPackets.Velocity(id,additive,v));
                if(!Arrays.equals(slow,PlayEntityPackets.writeMotion(id,additive,x,y,z)))throw new AssertionError("velocity "+i);
                cases++;
            }
            cases++;
        }
        System.out.println(cases+" exact direct packet bodies");
    }
}
