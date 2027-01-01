package calcite.world;

import calcite.runtime.StockSpawnSettings;
import calcite.test.StandaloneSkip;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Exact native cold in-memory scheduler order and actual retained quart/job handoff. */
public final class NativeStockBiomeScheduleTest {
    private static String hash(byte[] bytes)throws Exception{
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }
    private static String blockHash(FreshStockDecoration cohort,ChunkPos block)throws Exception{
        var bytes=new ByteArrayOutputStream(16*1536*4);
        for(int dz=0;dz<4;dz++)for(int dx=0;dx<4;dx++){
            var p=new ChunkPos((block.x()<<2)+dx,(block.z()<<2)+dz);
            var row=cohort.quart(p);
            if(row.size()!=24)throw new AssertionError("wrong biome row count");
            for(var sec:row)for(int x=0;x<4;x++)for(int y=0;y<4;y++)for(int z=0;z<4;z++){
                int b=sec.get(x,y,z);
                for(int i=0;i<4;i++)bytes.write(b>>>(8*i));
            }
        }
        return hash(bytes.toByteArray());
    }
    private static String line(NativeStockBiomeSchedule.Job j){
        String k=switch(j.kind()){case STARTS->"S";case BIOMES->"B";case TERRAIN->"T";case DECORATE->"D";case FINISH->"F";default->throw new AssertionError();};
        return k+"|"+j.pos().x()+"|"+j.pos().z();
    }
    public static void main(String[] args)throws Exception{
        boolean onlyOrder=args.length==1&&args[0].equals("--order");
        if(args.length>2||args.length==1&&!onlyOrder)
            throw new IllegalArgumentException("[--order | native trace FULL native file]");
        var pos=new ChunkPos(3,1);
        var d=FeatureDependencyPlan.passes(pos,1);
        var t=List.copyOf(FeatureDependencyPlan.terrainFor(d));
        var plan=NativeStockBiomeSchedule.plan(pos,t,d);
        List<String> all;
        if(args.length==2)all=Files.readAllLines(Path.of(args[0]));
        else try(var in=Objects.requireNonNull(NativeStockBiomeScheduleTest.class.getResourceAsStream("native-stock-biome-schedule.txt"))){
            all=new String(in.readAllBytes(),StandardCharsets.UTF_8).lines().toList();
        }
        var lines=all.stream().filter(v->v.matches("[SBTDF]\\|.*")).toList();
        if(plan.size()!=lines.size())throw new AssertionError("native job count "+plan.size()+" != "+lines.size());
        for(int i=0;i<plan.size();i++){
            final var j=plan.get(i);String prefix=line(j),expected=lines.get(i);
            if(!expected.equals(prefix)&&!(j.kind()==NativeStockBiomeSchedule.Kind.BIOMES&&expected.startsWith(prefix+"|")))
                throw new AssertionError("native order at "+i+": "+prefix+" != "+expected);
        }
        if(onlyOrder){
            System.out.println("exact native cold job order: "+plan.size());
            return;
        }

        String env=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(env==null)StandaloneSkip.missing("verified stock play assets");
        Path root=Path.of(env),bundle=root.resolve("server-26.4.1.jar");
        var surface=SurfaceAssets.open(root.resolve("surface.json.gz")); var carver=CarverAssets.open(root.resolve("carvers.json.gz"));
        var templates=StockStructureTemplates.open(bundle);
        var farm=StockSpawnSettings.load(bundle);
        var level=new NoiseTerrain.Level(-64,384);
        var source=ClimateBiomeSource.read(Map.of("type","minecraft:multi_noise","preset","minecraft:overworld"));
        var cohort=FreshStockDecoration.withNativeStockBiomeSchedule(pos,"minecraft:overworld",0,level,source,
                surface,carver,root.resolve("features.gz"),templates);
        if(!cohort.nativeBiomeOrder().equals(plan))throw new AssertionError("wrong owner plan");
        int jobs=0,biomeRows=0,terrainRows=0,decorations=0;
        while(cohort.hasPendingStage()){
            var job=cohort.nextNativeBiomeJob();
            if(!plan.get(jobs).equals(job))throw new AssertionError("cursor skipped a job");
            if((job.kind()==NativeStockBiomeSchedule.Kind.DECORATE)!=Objects.equals(cohort.nextDecoration(),job.pos()))
                throw new AssertionError("wrong mutable decoration claim");
            if(!cohort.advance())throw new AssertionError("missing pending job");
            switch(job.kind()){
                case BIOMES -> {
                    String actual=line(job)+"|"+blockHash(cohort,job.pos());
                    if(!lines.get(jobs).equals(actual))throw new AssertionError("actual native quart block "+actual+" != "+lines.get(jobs));
                    biomeRows+=16;
                }
                case TERRAIN -> terrainRows++;
                case DECORATE -> decorations++;
                default -> {}
            }
            jobs++;
            if(cohort.hasPendingStage()&&cohort.takeManagedPartWay().isPresent())throw new AssertionError("premature publication");
        }
        if(jobs!=plan.size()||terrainRows!=225||decorations!=94||biomeRows!=400||cohort.nativeBiomeBlocks()!=25||cohort.advance())
            throw new AssertionError("incomplete native cohort");
        var columns=cohort.takeManagedGeneratedFull().orElseThrow();
        if(columns.size()!=9||!farm.provesNoInitialFarm(0,pos,columns.get(pos).terrain().column()))throw new AssertionError("actual FULL stock owner");
        byte[] actual=FreshStockLighting.parkManagedGeneratedFull(columns.get(pos),0).bytes();
        byte[] nativeFull;
        if(args.length==2)nativeFull=Files.readAllBytes(Path.of(args[1]));
        else try(var in=Objects.requireNonNull(NativeStockBiomeScheduleTest.class.getResourceAsStream("native-managed-generated-full.nbt"))){
            nativeFull=in.readAllBytes();
        }
        if(!Arrays.equals(actual,nativeFull))throw new AssertionError("native FULL differs: "+actual.length+" "+hash(actual)+" vs "+nativeFull.length+" "+hash(nativeFull));
        var outDigest=MessageDigest.getInstance("SHA-256");
        Path physical=Files.createTempDirectory("native-biome-schedule-");
        try{
            for(var at:FeatureDependencyPlan.window(pos,1)){
                byte[] body=at.equals(pos)?actual:FreshStockLighting.parkManagedNoiseInitializeLight(columns.get(at),0).bytes();
                outDigest.update(body);
                try(var region=AnvilRegionFile.open(physical,at.regionX(),at.regionZ(),true)){
                    region.write(at,body,AnvilCompression.DEFLATE,42);
                }
                try(var region=AnvilRegionFile.openReadOnly(physical,at.regionX(),at.regionZ())){
                    if(!Arrays.equals(body,region.read(at).orElseThrow()))throw new AssertionError("cold handoff changed "+at);
                }
            }
        }finally{try(var files=Files.walk(physical)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
        String outputHash=HexFormat.of().formatHex(outDigest.digest());
        if(!outputHash.equals("bd5b62bf9b26307872101f4c0f313422af2d1da8bd3cfd2ed0d61dcbdd006208"))
            throw new AssertionError("nine retained column output changed: "+outputHash);
        System.out.println("native aligned order "+jobs+" jobs, "+biomeRows+" rows, "+terrainRows+" terrain, "+decorations+" decoration, FULL "+actual.length+" bytes "+hash(actual)+", nine cold Anvil outputs "+outputHash);
    }
}
