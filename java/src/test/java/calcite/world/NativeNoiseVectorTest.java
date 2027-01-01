package calcite.world;

import calcite.data.JsonReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Reuse actual native volume words, independently check arbitrary
 * masked accumulation and signed zero on the former scalar owner. */
public final class NativeNoiseVectorTest {
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static void check(boolean ok,String label){if(!ok)throw new AssertionError(label);}
    private static int bits(float f){return Float.floatToRawIntBits(f);}
    private static double read(Map<?,?> m,String k){return Double.parseDouble(SurfaceAssets.text(m.get(k)));}
    private static void exact(float[] a,float[] b,String label){
        check(a.length==b.length,label+" size");
        for(int i=0;i<a.length;i++)check(bits(a[i])==bits(b[i]),label+" word "+i);
    }
    public static void main(String[] args)throws Exception{
        boolean loaded=NoiseVolumeVectors.KERNEL!=null;
        String expected=System.getProperty("calcite.expectNoiseVectorProvider");
        if(expected!=null)check(loaded==Boolean.parseBoolean(expected),"optional provider availability");
        var src=Objects.requireNonNull(NativeNoiseVectorTest.class.getResourceAsStream("/native-cell-rectangles/noise-cases.json"));
        var rows=ClimateRouter.list(JsonReader.parseFrame(new String(src.readAllBytes(),StandardCharsets.UTF_8)));
        src.close();
        var scratch=new NoiseLattice.VolumeScratch(true);
        var scalar=new NoiseLattice.VolumeScratch();
        int words=0,active=0,poison=0,accumulated=0,vectorCases=0,scalarCases=0;
        for(var row:rows){
            var r=SurfaceAssets.map(row);var input=SurfaceAssets.map(r.get("input"));
            String id=SurfaceAssets.text(r.get("id"));
            var noise=NativeCellRectangleTest.make(input);
            int[] n=ClimateRouter.list(input.get("volume")).stream().mapToInt(SurfaceAssets::i).toArray();
            var v=new TerrainNoise.Volume(n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7],n[8]);
            double xz=read(input,"xz_scale"),ys=read(input,"y_scale");float amp=(float)read(input,"amplitude");
            var before=scratch.vectors();var made=new float[v.size()];
            noise.addNativeVolume(v,xz,ys,amp,made,null,scratch);
            check(made.length*4==SurfaceAssets.i(r.get("bytes"))&&NativeCellRectangleTest.sha(made).equals(r.get("sha256")),
                    id+" native f32");
            words+=made.length;
            if(scratch.vectors().vector()>before.vector())vectorCases++;else scalarCases++;
            var mask=new byte[v.size()];var masked=new float[v.size()];
            for(int i=0;i<mask.length;i++){
                mask[i]=(byte)((i%7!=0&&(i/v.height())%3!=0)?1:0);
                masked[i]=mask[i]!=0?0f:POISON;
            }
            noise.addNativeVolume(v,xz,ys,amp,masked,mask,scratch);
            for(int i=0;i<masked.length;i++){
                if(mask[i]!=0){check(bits(masked[i])==bits(made[i]),id+" active");active++;}
                else{check(bits(masked[i])==bits(POISON),id+" poison");poison++;}
            }
            // Same seeded layer sequence and initial output, but the
            // reference scratch cannot load the optional run evaluator.
            var initial=new float[v.size()];
            for(int i=0;i<initial.length;i++)initial[i]=mask[i]==0?POISON:
                    switch(i%5){case 0->-0f;case 1->0f;case 2->.125f;case 3->-.25f;default->.75f;};
            var ordinary=initial.clone();var accelerated=initial.clone();
            noise.addNativeVolume(v,xz,ys,amp,ordinary,mask,scalar);
            noise.addNativeVolume(v,xz,ys,amp,accelerated,mask,scratch);
            exact(ordinary,accelerated,id+" nonzero accumulated");accumulated+=initial.length;
            Arrays.fill(mask,(byte)0);Arrays.fill(masked,POISON);
            noise.addNativeVolume(v,xz,ys,amp,masked,mask,scratch);
            for(float f:masked)check(bits(f)==bits(POISON),id+" inactive");
        }
        // A raw nonfinite active value must leave the optional block
        // untouched before its scalar fallback, preserving NaN payload,
        // infinities and zero-sign results. These are local arithmetic
        // controls, not claims about native malformed coordinates.
        var v=new TerrainNoise.Volume(5,49,5,0,-64,0,4,8,4);
        var noise=TerrainNoise.perlin(TerrainNoise.RandomKind.XOROSHIRO,4);
        var a=new float[v.size()];
        for(int i=0;i<a.length;i++)a[i]=switch(i%9){case 0->POISON;case 1->Float.NEGATIVE_INFINITY;
            case 2->Float.POSITIVE_INFINITY;case 3->-0f;default->0f;};
        var b=a.clone();
        noise.addNativeVolume(v,.125,0,0f,a,null,scalar);noise.addNativeVolume(v,.125,0,0f,b,null,scratch);
        exact(a,b,"active exceptional and signed zero fallback");
        var c=scratch.vectors();
        check(rows.size()==34&&words==36854&&active==20311&&poison==16543&&accumulated==words,"fixture coverage");
        if(NoiseVolumeVectors.COUNT&&loaded&&!Boolean.getBoolean("calcite.referenceNativeCellRectangles"))
            check(c.vector()>0&&c.vector()<=c.active()&&vectorCases>0&&scalarCases>0,"no actual vector work");
        else check(c.vector()==0,"unexpected vector work");
        System.out.printf("provider=%s; %d actual native volumes, %d f32 / %d active / %d poison; %d accumulated + %d exceptional/zero controls, %d vector cases / %d scalar; %d/%d actual active octave lanes vectorized (%d run calls)%n",
                loaded,rows.size(),words,active,poison,accumulated,a.length,vectorCases,scalarCases,c.vector(),c.active(),c.calls());
    }
}
