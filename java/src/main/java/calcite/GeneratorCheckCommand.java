package calcite;

import calcite.world.SavedMapRenderer.Area;
import calcite.world.StockGeneratorChecker;
import calcite.world.StockGeneratorRenderer;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Standalone native-style deterministic stock generator check. */
final class GeneratorCheckCommand {
    private record Job(Path assets,long seed,String dimension,Area area,List<Integer> widths){}
    private static Job parse(String[] args){
        if(args.length<2||!args[1].equals("vanilla"))throw new IllegalArgumentException("only the stock vanilla generator is available");
        Path assets=null;long seed=0;String dimension="minecraft:overworld";
        Area area=StockGeneratorRenderer.HERE;List<Integer> widths=List.of(1,4,8);
        var seen=new HashSet<String>();
        for(int i=2;i<args.length;i++){
            String option=args[i];if(!seen.add(option))throw new IllegalArgumentException("duplicate option "+option);
            if(++i>=args.length)throw new IllegalArgumentException("missing value for "+option);
            String value=args[i];
            switch(option){
                case "--assets"->assets=Path.of(value);
                case "--seed"->seed=GeneratorRenderCommand.seed(value);
                case "--dimension"->dimension=value.contains(":")?value:"minecraft:"+value;
                case "--area"->{
                    String[] parts=value.split(",",-1);if(parts.length!=4)throw new IllegalArgumentException("expected X1,Z1,X2,Z2");
                    int[] n=new int[4];for(int j=0;j<4;j++){
                        n[j]=Integer.parseInt(parts[j].trim());if(Math.abs((long)n[j])>30000000)throw new IllegalArgumentException("area exceeds world border");
                    }
                    area=new Area(Math.min(n[0],n[2]),Math.min(n[1],n[3]),Math.max(n[0],n[2]),Math.max(n[1],n[3]));
                }
                case "--workers"->{
                    String[] words=value.split(",",-1);
                    if(words.length>StockGeneratorChecker.MAX_WIDTHS)throw new IllegalArgumentException("give 1..8 worker counts, each 1..256");
                    widths=Arrays.stream(words).map(String::trim).map(Integer::parseInt).toList();
                }
                default->throw new IllegalArgumentException("unknown generator check option "+option);
            }
        }
        if(assets==null)throw new IllegalArgumentException("--assets DIR is required for stock generation");
        if(!Set.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end").contains(dimension))
            throw new IllegalArgumentException("there's no stock dimension "+dimension);
        StockGeneratorChecker.runs(widths);
        return new Job(assets,seed,dimension,area,widths);
    }
    static String mismatchText(StockGeneratorChecker.Mismatch m){
        String header="Chunk "+m.chunk().x()+", "+m.chunk().z()+" isn't the same with --workers "+m.compared().workers()
                +(m.compared().reversed()?" in reverse order":"")+" as with --workers "+m.baseline().workers();
        String detail=m.at()!=null?"The "+m.kind()+" at "+m.at().x()+", "+m.at().y()+", "+m.at().z()
                +" was "+calcite.wire.ClientDebugDiagnostics.escape(m.before())
                +" and is now "+calcite.wire.ClientDebugDiagnostics.escape(m.after()):
                "Its blocks and biomes are the same. What isn't, by its name in the saved chunk: "+String.join(", ",m.parts());
        return header+"\n"+detail;
    }
    static int run(String[] args){
        Job job;
        try{job=parse(args);}catch(IllegalArgumentException invalid){System.err.println("Invalid generator check options: "+invalid.getMessage());return 2;}
        try{
            var result=StockGeneratorChecker.check(StockGeneratorRenderer.Inputs.in(job.assets),job.seed,job.dimension,job.area,job.widths,System.err::println);
            if(!result.equal()){
                var m=result.mismatch();
                System.err.println(mismatchText(m));
                return 1;
            }
            for(var run:result.runs())System.out.printf("%d chunks, %d worker(s)%s, peak %d active%n",
                    run.chunks(),run.run().workers(),run.run().reversed()?" reversed":"",run.peakActive());
            int x1=(job.area.x1()>>4)*16,x2=(job.area.x2()>>4)*16+15,z1=(job.area.z1()>>4)*16,z2=(job.area.z2()>>4)*16+15;
            System.out.printf("The same with --workers %s, and with --workers %d in reverse order. Chunks: %d of %s, from %d, %d to %d, %d%n",
                    String.join(",",job.widths.stream().map(String::valueOf).toList()),job.widths.getLast(),
                    result.chunks(),job.dimension,x1,z1,x2,z2);
            return 0;
        }catch(IOException|RuntimeException failure){System.err.println("Generator check failed: "+failure.getMessage());return 1;}
    }
}
