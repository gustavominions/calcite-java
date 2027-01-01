package calcite.world;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;

/** Independent native clamped/translate + corner_values transcript on seven
 * already supported stock graphs; this is never sent to any compute device. */
public final class NativeClampedStockPlansTest {
    private static final String DIGEST="cdf243dca223b26013b8e73ad6ff89b85e93ae939ac88f549e9829255b23fe98";
    private record Setting(String id,int low,int height){}
    private static void word(ByteArrayOutputStream out,int value){
        for(int i=0;i<4;i++)out.write(value>>>(8*i));
    }
    private static void blob(ByteArrayOutputStream out,byte[] b){word(out,b.length);out.writeBytes(b);}
    private static void check(boolean v,String why){if(!v)throw new AssertionError(why);}
    private static void refuses(Runnable f){
        try{f.run();}catch(IllegalArgumentException expected){return;}
        throw new AssertionError("unexpected accepted stock plan");
    }
    public static void main(String[] args)throws Exception{
        var out=new ByteArrayOutputStream();
        int accepted=0,empty=0,differentOuter=0,fullBytes=0,cornerBytes=0,cpuBytes=0;
        for(var s:new Setting[]{new Setting("overworld",-64,384),new Setting("large_biomes",-64,384),
                new Setting("amplified",-64,384),new Setting("nether",0,128),new Setting("end",0,128),
                new Setting("caves",-64,192),new Setting("floating_islands",0,256)}){
            var owner=new NoiseTerrain(s.id(),3070);
            for(var level:new NoiseTerrain.Level[]{new NoiseTerrain.Level(-32,96),new NoiseTerrain.Level(-96,128),
                    new NoiseTerrain.Level(96,288),new NoiseTerrain.Level(1024,16),new NoiseTerrain.Level(-128,16)}){
                int low=Math.max(s.low(),level.minY()),height=Math.min(s.low()+s.height(),level.topExclusive())-low;
                blob(out,s.id().getBytes(StandardCharsets.UTF_8));
                for(int n:new int[]{level.minY(),level.height(),low,height})word(out,n);
                if(height<=0){
                    refuses(()->owner.nativeStockCornerPlan(-3,5,level));
                    refuses(()->owner.cpuFillReference(-3,5,level));
                    empty++;continue;
                }
                var cut=owner.cpuFillReference(-3,5,level);
                var full=owner.nativeStockPlan(cut,-3,5,level);
                var corners=owner.nativeStockCornerPlan(-3,5,level);
                var g=corners.reference().layout();
                check(g.equals(cut.corners())&&g.low()==low&&g.height()==height,"clamped grid "+s.id());
                check(full.stockProgramTextMatches(owner.nativeProgramText(cut,-3,5,level,full.bindStockNoise(owner))),"bound source "+s.id());
                if(!level.equals(new NoiseTerrain.Level(low,height))){
                    // Two levels can intersect the stock shape at exactly the
                    // same rows. They must not exchange an owned CPU fill.
                    refuses(()->owner.nativeStockPlan(cut,-3,5,new NoiseTerrain.Level(low,height)));
                    differentOuter++;
                }
                byte[] a=full.write(),b=corners.plan().write();
                int[] words=corners.reference().nativeWords();
                check(full.resultBytes()==cut.nativeWords().length*4L&&
                        corners.plan().resultBytes()==words.length*4L,"stock result stride "+s.id());
                check(Arrays.equals(words,Arrays.copyOf(cut.nativeWords(),cut.layout().states())),"stock CPU fill corner prefix");
                blob(out,a);blob(out,b);word(out,words.length*4);for(int n:words)word(out,n);
                fullBytes+=a.length;cornerBytes+=b.length;cpuBytes+=words.length*4;accepted++;
            }
        }
        byte[] actual=out.toByteArray();
        if(args.length>0){
            byte[] expected=Files.readAllBytes(Path.of(args[0]));
            int at=Arrays.mismatch(expected,actual);
            check(at<0,"native clamped stock plans/corners first difference at byte "+at);
        }
        check(DIGEST.equals(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(actual))),"native transcript digest");
        check(accepted==21&&empty==14&&differentOuter>0,"incomplete clamped coverage");
        System.out.printf("clamped stock plans: %d full (%d bytes), %d corners (%d bytes), %d raw CPU corner bytes; %d empty shapes and %d foreign outer-level cuts refused; %d bytes sha256 %s%n",
                accepted,fullBytes,accepted,cornerBytes,cpuBytes,empty,differentOuter,actual.length,DIGEST);
    }
}
