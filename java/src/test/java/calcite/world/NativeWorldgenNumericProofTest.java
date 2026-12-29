package calcite.world;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Native CPU oracle only, src/gpu/proof.calx on 0a957126 with Calx
 * d41d6e119a66 --release x86-64-v3. No card/helper is used. */
public final class NativeWorldgenNumericProofTest {
    private static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static ByteBuffer words(byte[] bytes){return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);}

    public static void main(String[] args)throws Exception {
        byte[] q=NativeWorldgenNumericProof.questions(),a=NativeWorldgenNumericProof.answers(q);
        check(q.length==144000&&a.length==576000,"native question/answer sizes");
        check(sha(q).equals("98e9e30a749ea0e2f8f64abaeb776b6a0d2dd0fdcbe9ec0cdd0a9c1996f88110"),"native question hash");
        check(sha(a).equals("98fc58a18df181f5182cbf663f06d6caf102a3a7e5391ebad6e11df078e677ee"),"native answer hash");
        if(args.length==1) {
            var nativeResult=Files.readAllBytes(Path.of(args[0]));
            check(nativeResult.length==q.length+a.length,"native corpus length");
            check(Arrays.equals(nativeResult,0,q.length,q,0,q.length) &&
                Arrays.equals(nativeResult,q.length,nativeResult.length,a,0,a.length),"native bytewise comparison");
        }
        // Every result lane participates in the offline comparison, even
        // the integer/NaN payload ones which ordinary f32 comparisons omit.
        check(NativeWorldgenNumericProof.agrees(q,a),"equal corpus");
        for(int lane=0;lane<12;lane++){
            int i=(3001*12+lane)*8;
            a[i]^=1;
            check(!NativeWorldgenNumericProof.agrees(q,a),"corrupt lane "+lane);
            a[i]^=1;
        }
        check(!NativeWorldgenNumericProof.agrees(q,Arrays.copyOf(a,a.length-1)),"truncated answer");
        check(!NativeWorldgenNumericProof.agrees(Arrays.copyOf(q,q.length-8),a),"truncated questions");
        try{NativeWorldgenNumericProof.answers(new byte[0]);throw new AssertionError("bad questions admitted");}
        catch(IllegalArgumentException expected){}

        // The native proof is deliberately sensitive to contraction:
        // a product is rounded and its negation stored separately.
        var ask=words(q);var give=words(a);
        int gone=0,odd=0,fused=0;
        for(int i=0;i<NativeWorldgenNumericProof.COUNT;i++){
            long rawA=ask.getLong(i*24),rawB=ask.getLong(i*24+8);
            double x=Double.longBitsToDouble(rawA),y=Double.longBitsToDouble(rawB),
                    z=ask.getDouble(i*24+16),product=x*y;
            if(!Double.isFinite(product)||Math.abs(product)<1e-280)continue;
            long w=give.getLong(i*96);
            if(w==0)gone++;
            if((rawA&0x3ffffff)!=0&&(rawB&0x3ffffff)!=0)odd++;
            if(Double.doubleToLongBits(Math.fma(x,y,z))!=w)fused++;
        }
        check(gone>3000&&odd>2000&&fused>2000,"missing independent fused-step witness");
        System.out.printf("native CPU numeric proof: 6000 questions, 72000 answers, 720000 exact oracle bytes; %d rounded zeros, %d nontrivial products, %d fused differences; 15 refusals%n",
                gone,odd,fused);
    }
}
