import calcite.world.PackedPalette;
import calcite.world.RuntimePalette;
import java.util.Arrays;
import java.util.Random;

/** Times block section unpack/growth/counting or random reads; checksum complete outputs separately. */
public final class PaletteBulkBench {
    private static volatile Object sink;
    public static void main(String[] args) {
        String profile=args[0];
        int distinct=args.length>1?Integer.parseInt(args[1]):17;
        int sections=8, entries=4096, work=192, registry=37840;
        var random=new Random(60945);
        var source=new int[sections][entries];
        var packed=new PackedPalette[sections];
        var containers=new RuntimePalette[sections];
        var disk=new RuntimePalette.DiskData[sections];
        var blocks=RuntimePalette.Kind.BLOCK_STATES;
        for(int i=0;i<sections;i++){
            var palette=new RuntimePalette(blocks,registry,0);
            for(int j=0;j<entries;j++){
                source[i][j] = ((j<distinct?j:random.nextInt(distinct))*73)%registry;
                palette.set(j,source[i][j]);
            }
            packed[i]=PackedPalette.blocks(source[i]);
            containers[i]=palette;
            disk[i]=palette.pack();
        }
        long hash=1;
        for(int r=0;r<30;r++){
            var output=new Object[work];
            var reads=new long[work];
            long start=System.nanoTime();
            for(int i=0;i<work;i++){
                int column=i & (sections-1);
                switch(profile){
                    case "unpack" -> output[i]=RuntimePalette.unpack(blocks,registry,disk[column]);
                    case "counts" -> output[i]=containers[column].counts();
                    case "reads" -> {
                        var palette=packed[column];
                        long s=0;
                        for(int j=0;j<entries;j++)s+=palette.get((j*71+i)&(entries-1));
                        reads[i]=s;
                    }
                    case "growth" -> {
                        var p=new RuntimePalette(blocks,registry,0);
                        for(int j=0;j<entries;j++)p.set(j,source[column][j]);
                        output[i]=p;
                    }
                    default -> throw new IllegalArgumentException(profile);
                }
            }
            long elapsed=System.nanoTime()-start;
            sink=profile.equals("reads")?reads:output;
            for(int i=0;i<sections;i++){
                hash=31*hash+reads[i];
                if(output[i] instanceof RuntimePalette p) {
                    hash=31*hash+Arrays.hashCode(p.wire());
                    var d=p.pack();
                    hash=31*hash+Arrays.hashCode(d.palette());
                    hash=31*hash+Arrays.hashCode(d.data());
                }else if(output[i]!=null)hash=31*hash+output[i].hashCode();
            }
            if(r>=16)System.out.println(elapsed/(work*1000.0));
        }
        System.out.println("checksum "+hash);
    }
}
