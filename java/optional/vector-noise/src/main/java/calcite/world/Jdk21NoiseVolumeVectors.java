package calcite.world;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;

/** Local optional JDK21 incubator provider. No dependencies of the
 * main java-port classes, nor global JVM flags or native libraries. */
final class Jdk21NoiseVolumeVectors implements NoiseVolumeVectors.Kernel {
    private static final VectorSpecies<Float> S=FloatVector.SPECIES_256;
    private static final long ALL=(1L<<8)-1L;
    public boolean available(){return FloatVector.SPECIES_PREFERRED.vectorBitSize()>=S.vectorBitSize();}

    private static FloatVector splat(float f){return FloatVector.broadcast(S,f);}
    private static FloatVector lerp(FloatVector weight,FloatVector base,FloatVector end){
        return base.add(weight.mul(end.sub(base)));
    }
    public int addRun(float[] out,byte[] mask,int off,float[] yr,float[] ay,int start,int end,
                      float amp,float ax,float az,
                      float d000,float d100,float d010,float d110,float d001,float d101,float d011,float d111,
                      float y000,float y100,float y010,float y110,float y001,float y101,float y011,float y111){
        var vd000=splat(d000);var vd100=splat(d100);var vd010=splat(d010);var vd110=splat(d110);
        var vd001=splat(d001);var vd101=splat(d101);var vd011=splat(d011);var vd111=splat(d111);
        var wx=splat(ax);var wz=splat(az);var wAmp=splat(amp);
        var vy000=splat(y000);var vy100=splat(y100);var vy010=splat(y010);var vy110=splat(y110);
        var vy001=splat(y001);var vy101=splat(y101);var vy011=splat(y011);var vy111=splat(y111);
        int y=start;
        for(;y+S.length()<=end;y+=S.length()){
            long live=ALL;
            if(mask!=null){
                live=0;
                for(int i=0;i<S.length();i++)if(mask[off+y+i]!=0)live|=1L<<i;
                if(live==0)continue;
            }
            var active=VectorMask.fromLong(S,live);
            var current=FloatVector.fromArray(S,out,off+y,active);
            // A finite stock owner cannot produce a nonfinite active
            // input here. Preserve unusual caller data on the former
            // scalar path, including any raw NaN payloads.
            if(!current.test(VectorOperators.IS_FINITE).allTrue())break;
            var ry=FloatVector.fromArray(S,yr,y);var ry1=ry.sub(1f);
            var wy=FloatVector.fromArray(S,ay,y);
            var c000=vd000.add(vy000.mul(ry));var c100=vd100.add(vy100.mul(ry));
            var c010=vd010.add(vy010.mul(ry1));var c110=vd110.add(vy110.mul(ry1));
            var c001=vd001.add(vy001.mul(ry));var c101=vd101.add(vy101.mul(ry));
            var c011=vd011.add(vy011.mul(ry1));var c111=vd111.add(vy111.mul(ry1));
            var value=lerp(wz,lerp(wy,lerp(wx,c000,c100),lerp(wx,c010,c110)),
                    lerp(wy,lerp(wx,c001,c101),lerp(wx,c011,c111)));
            // Separate lane mul and add, no fma, reassociation, lane
            // reduction, modified octave order or synthetic result.
            current.add(wAmp.mul(value)).intoArray(out,off+y,active);
        }
        return y;
    }
}
