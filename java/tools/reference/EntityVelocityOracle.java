package calcite.rig.vanilla;

import calcite.wire.PackedVelocity;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.Arrays;
import java.util.SplittableRandom;
import net.minecraft.network.LpVec3;
import net.minecraft.world.phys.Vec3;

public final class EntityVelocityOracle {
    public static void main(String[] args) throws Exception {
        int count=0;
        double[] boundary={0,-0.0,Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY,
                3.051944088384301e-5,Math.nextDown(3.051944088384301e-5),Math.nextUp(3.051944088384301e-5),
                1,Math.nextUp(1.0),2,3,Math.nextUp(3.0),4,Math.nextUp(4.0),17179869183.0};
        for(double a:boundary) for(double b:boundary) {
            compare(a,b,-a);
            count++;
        }
        var rng=new SplittableRandom(0x77947C31L);
        for(int i=0;i<4096;i++) {
            double scale=Math.scalb(1.0,rng.nextInt(-20,37));
            compare(rng.nextDouble(-scale,scale),rng.nextDouble(-scale,scale),rng.nextDouble(-scale,scale));
            count++;
        }
        System.out.println("Mojang LpVec3 differential: "+count+" exact encodings and decoded double-bit triples");
    }
    private static void compare(double x,double y,double z) throws Exception {
        var out=Unpooled.buffer();
        try {
            LpVec3.write(out,new Vec3(x,y,z));
            byte[] official=ByteBufUtil.getBytes(out);
            byte[] actual=PackedVelocity.encode(new PackedVelocity.Vec(x,y,z));
            if(!Arrays.equals(official,actual)) throw new AssertionError("encoding mismatch for "+new Vec3(x,y,z));
            var a=LpVec3.read(out);
            var b=PackedVelocity.decode(actual);
            if(out.isReadable() || Double.doubleToRawLongBits(a.x)!=Double.doubleToRawLongBits(b.x()) ||
                    Double.doubleToRawLongBits(a.y)!=Double.doubleToRawLongBits(b.y()) ||
                    Double.doubleToRawLongBits(a.z)!=Double.doubleToRawLongBits(b.z()))
                throw new AssertionError("velocity decode differs for "+new Vec3(x,y,z));
        } finally { out.release(); }
    }
}
