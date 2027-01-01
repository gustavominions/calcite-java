package calcite.world;

import calcite.data.JsonReader;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Pinned native volume words with heterogeneous cell runs, masked
 * inactive poison, and per-octave source-shaped permutation counts. */
public final class NativeCellRectangleTest {
    private static final float POISON=Float.intBitsToFloat(0x7fc04a17);
    private static void check(boolean ok,String detail){if(!ok)throw new AssertionError(detail);}
    private static float f(Map<?,?> m,String k){return Float.parseFloat(SurfaceAssets.text(m.get(k)));}
    private static double d(Map<?,?> m,String k){return Double.parseDouble(SurfaceAssets.text(m.get(k)));}
    private static TerrainNoise make(Map<?,?> input){
        var random=TerrainNoise.RandomKind.valueOf(SurfaceAssets.text(input.get("random")).toUpperCase(Locale.ROOT));
        long seed=Long.parseLong(SurfaceAssets.text(input.get("seed")));
        var noise=SurfaceAssets.map(input.get("noise"));String type=SurfaceAssets.text(noise.get("type"));
        return switch(type){
            case "perlin" -> TerrainNoise.perlin(random,seed);
            case "smeared" -> TerrainNoise.smeared(random,seed,d(noise,"fudge_y_scale"));
            case "fbm" -> TerrainNoise.fbm(random,seed,SurfaceAssets.i(noise.get("first_octave")),
                    d(noise,"smear_scale_y"),d(noise,"value_factor"));
            case "normal","legacy_nether" -> {
                var p=SurfaceAssets.map(noise.get("parameters"));
                var modifiers=p.get("amplitude_modifiers") instanceof List<?> l
                        ?l.stream().map(x->((Number)x).doubleValue()).toList():List.<Double>of();
                var norm=Boolean.FALSE.equals(p.get("normalize"))?TerrainNoise.Normalization.DISABLED:
                        "legacy".equals(p.get("normalize"))?TerrainNoise.Normalization.LEGACY:TerrainNoise.Normalization.ENABLED;
                yield TerrainNoise.normal(random,seed,new TerrainNoise.NormalParameters(
                        p.get("base_amplitude") instanceof Number n?n.doubleValue():1.0,SurfaceAssets.i(p.get("base_octave")),
                        p.containsKey("octave_count")?SurfaceAssets.i(p.get("octave_count")):1,norm,modifiers),type.equals("legacy_nether"));
            }
            default -> throw new AssertionError("foreign witness type");
        };
    }
    private static int bits(float f){return Float.floatToRawIntBits(f);}
    private static String sha(float[] v)throws Exception{
        var b=ByteBuffer.allocate(v.length*4);for(float f:v)b.putInt(bits(f));
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(b.array()));
    }
    public static void main(String[] args)throws Exception{
        var input=Objects.requireNonNull(NativeCellRectangleTest.class.getResourceAsStream("/native-cell-rectangles/noise-cases.json"));
        var cases=ClimateRouter.list(JsonReader.parseFrame(new String(input.readAllBytes(),StandardCharsets.UTF_8)));
        input.close();
        int rawWords=0,activeWords=0,poisonWords=0,fallbacks=0,shared=0;
        boolean candidate=Boolean.getBoolean("calcite.referenceNativeCellRectangles");
        boolean counting=Boolean.getBoolean("calcite.countNativeCellRectangles");
        var scratch=new NoiseLattice.VolumeScratch();
        for(var raw:cases){
            var row=SurfaceAssets.map(raw);var spec=SurfaceAssets.map(row.get("input"));
            var id=SurfaceAssets.text(row.get("id"));var lattice=make(spec);
            int[] n=ClimateRouter.list(spec.get("volume")).stream().mapToInt(SurfaceAssets::i).toArray();
            var v=new TerrainNoise.Volume(n[0],n[1],n[2],n[3],n[4],n[5],n[6],n[7],n[8]);
            double xz=d(spec,"xz_scale"),ys=d(spec,"y_scale");float amp=f(spec,"amplitude");
            var before=scratch.cellCounts();
            var actual=new float[v.size()];
            lattice.addNativeVolume(v,xz,ys,amp,actual,null,scratch);
            check(actual.length*4==SurfaceAssets.i(row.get("bytes"))&&sha(actual).equals(row.get("sha256")),id+" native f32");
            rawWords+=actual.length;
            var after=scratch.cellCounts();
            if(after.groupedOctaves()>before.groupedOctaves())shared++;
            else fallbacks++;
            var mask=new byte[v.size()];var masked=new float[v.size()];
            for(int i=0;i<mask.length;i++){
                mask[i]=(byte)((i%7!=0&&(i/v.height())%3!=0)?1:0);
                masked[i]=mask[i]==0?POISON:0f;
            }
            lattice.addNativeVolume(v,xz,ys,amp,masked,mask,scratch);
            for(int i=0;i<mask.length;i++){
                if(mask[i]!=0){check(bits(masked[i])==bits(actual[i]),id+" active word");activeWords++;}
                else {check(bits(masked[i])==bits(POISON),id+" inactive poison");poisonWords++;}
            }
            var count=scratch.cellCounts();
            Arrays.fill(mask,(byte)0);Arrays.fill(masked,POISON);
            lattice.addNativeVolume(v,xz,ys,amp,masked,mask,scratch);
            for(float value:masked)check(bits(value)==bits(POISON),id+" inactive volume");
            var empty=scratch.cellCounts();
            check(empty.columnRuns()==count.columnRuns()&&empty.rectangleRuns()==count.rectangleRuns(),id+" inactive gradient read");
        }
        var totals=scratch.cellCounts();
        check(cases.size()==34&&rawWords==36854&&activeWords>0&&poisonWords>0,"incomplete native fixture");
        if(candidate&&counting)check(shared>0&&fallbacks>0&&totals.omittedPermutations()>0,"missing cell groups");
        else check(totals.omittedPermutations()==0,"unexpected cell groups");
        System.out.printf("%d actual native noise volumes, %d raw f32, %d active and %d poison lanes; %d shared cases / %d fallback, %d avoided permutation probes (%d→%d cell groups)%n",
                cases.size(),rawWords,activeWords,poisonWords,shared,fallbacks,totals.omittedPermutations(),
                totals.columnRuns(),totals.rectangleRuns());
    }
}
