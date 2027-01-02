package calcite.world;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.zip.GZIPInputStream;

/** Offline host layout, never a test of a GPU. */
public final class NativeWorldgenBatchTest {
    private static final List<String> ORDER=List.of("overworld","large_biomes","amplified","nether","end","caves","floating_islands");
    private static final List<String> RECEIPT_ORDER=List.of("overworld","amplified","large_biomes","nether","end","caves","floating_islands");
    private static NoiseTerrain.Level level(String key){
        return switch(key){
            case "overworld","amplified","large_biomes" -> new NoiseTerrain.Level(-64,384);
            case "caves" -> new NoiseTerrain.Level(-64,192);
            case "floating_islands" -> new NoiseTerrain.Level(0,256);
            default -> new NoiseTerrain.Level(0,128);
        };
    }
    private static final List<ChunkPos> SPOTS=List.of(new ChunkPos(-3,5),new ChunkPos(75,-75),new ChunkPos(0,0));
    private static void check(boolean b,String s){if(!b)throw new AssertionError(s);}
    private static void refuses(Runnable r){try{r.run();}catch(IllegalArgumentException expected){return;}throw new AssertionError("invalid batch");}
    private static void word(OutputStream out,int i)throws IOException{out.write(i);out.write(i>>>8);out.write(i>>>16);out.write(i>>>24);}
    private static void receipts(Path path)throws Exception{
        var all=new ByteArrayOutputStream();
        for(var name:RECEIPT_ORDER)for(int seed:new int[]{42,3070}){
            var pos=SPOTS.get(seed==42?0:1);var lev=level(name);
            var cut=new NoiseTerrain(name,seed).cpuFillReference(pos.x(),pos.z(),lev);
            var l=cut.layout();var words=cut.nativeWords();
            for(int v:new int[]{lev.minY(),lev.height(),l.states(),l.marks(),l.markWords(),l.heights(),l.cells(),l.cellCount(),words.length})word(all,v);
            for(int v:words)word(all,v);
        }
        byte[] raw=all.toByteArray();
        check(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw)).equals(
            "a54e988792a9f79ad076185cdb3dd9773e1e9d1374f92d33d16224930b857411"),"native cross-consumed receipt SHA");
        Files.write(path,raw);
    }
    private final BufferedReader expected;
    private int lines;
    private NativeWorldgenBatchTest(InputStream input){expected=new BufferedReader(new InputStreamReader(input,java.nio.charset.StandardCharsets.UTF_8));}
    private void eq(String got)throws IOException{
        String line=expected.readLine();++lines;
        if(!got.equals(line))throw new AssertionError("row "+lines+": "+got+" != "+line);
    }
    private static String numbers(List<Integer> a){return String.join(",",a.stream().map(String::valueOf).toList());}
    private void dispatch(String cut,NativeWorldgenBatch.Dispatch d)throws IOException{
        eq("D "+cut+" "+d.kernel()+" "+d.items()+" "+d.first()+" "+d.chunks()+" "+numbers(d.arguments()));
    }
    private static int[] sample(int n,int index){
        int[] words=new int[n];for(int i=0;i<n;i++)words[i]=31*i+index;
        return words;
    }
    private void run()throws Exception{
        int launches=0,realWords=0,checkedRuns=0,realRows=0;
        for(var name:ORDER){
            var owner=new NoiseTerrain(name,3070);var lev=level(name);
            var cut=owner.cpuFillReference(-3,5,lev);
            var plan=owner.nativeStockPlan(cut,-3,5,lev);
            var b=plan.hostBatch();
            eq("P "+name+" "+b.most);
            for(var slot:b.buffers)eq("B "+slot.slot()+" "+slot.kind()+" "+slot.unitBytes()+" "+slot.bytes());
            for(int slot:b.reloadConstants)eq("R "+slot);
            for(var d:b.once)dispatch("once",d);
            var rev=ByteBuffer.wrap(b.staged(SPOTS,true)).order(ByteOrder.LITTLE_ENDIAN);
            for(int i=0;i<b.most;i++)eq("T "+i+" "+Integer.toUnsignedLong(rev.getInt())+" "+Integer.toUnsignedLong(rev.getInt()));
            for(int slice:new int[]{0,2,7}){
                eq("S "+slice);var s=b.schedule(SPOTS.size(),slice);
                for(var d:s.reverse())dispatch("reverse",d);
                dispatch("sums",s.sum());
                for(var d:s.forward())dispatch("forward",d);
                launches+=s.reverse().size()+s.forward().size()+1;
            }
            var calls=new ArrayList<ChunkPos>();int per=b.wordsPerChunk;
            var same=b.check(SPOTS,2,sample(per,2),p->{calls.add(p);return sample(per,SPOTS.indexOf(p));});
            check(calls.equals(List.of(SPOTS.get(1),SPOTS.get(0),SPOTS.get(0),SPOTS.get(1),SPOTS.get(2))),"CPU high/low order");
            int[] num={0};
            var changed=b.check(SPOTS,2,sample(per,2),p->{int[] row=sample(per,SPOTS.indexOf(p));if(++num[0]==4)row[1]^=0x80000000;return row;});
            eq("C "+same.same+" "+changed.same);
            // Same three actual coordinates/fresh references in both orders;
            // corner-only/fill and coincident request positions remain distinct.
            for(boolean filling:new boolean[]{false,true}){
                var result=owner.checkStockBatch(SPOTS,2,lev,filling);
                check(result.same&&result.chunks==3,"actual CPU two-order "+name+"/"+filling);
                check(result.wordsPerChunk==(filling?cut.layout().end():cut.layout().states()),"stride");
                check(!Arrays.equals(result.firstSums(0),result.firstSums(1)),"separate CPU lanes");
                realWords+=2*result.chunks*result.wordsPerChunk;checkedRuns+=2;
            }
            if(name.equals("overworld")){
                refuses(()->NativeWorldgenPlan.read(plan.write()).hostBatch());
                refuses(()->b.schedule(0,1));refuses(()->b.schedule(b.most+1,1));refuses(()->b.schedule(2,-1));
                refuses(()->b.check(SPOTS,1,new int[7],p->sample(per,0)));
                var atCapacity=b.schedule(b.most,Integer.MAX_VALUE);
                check(atCapacity.sum().first()==0&&atCapacity.sum().chunks()==b.most,"full batch");
                var samePosition=owner.checkStockBatch(List.of(SPOTS.getFirst(),SPOTS.getFirst()),1,new NoiseTerrain.Level(-32,32),false);
                check(samePosition.same&&Arrays.equals(samePosition.firstSums(0),samePosition.firstSums(1)),"duplicate clipped corners");
            }
        }
        int scene=0;
        for(var name:RECEIPT_ORDER)for(int seed:new int[]{42,3070}){
            var owner=new NoiseTerrain(name,seed);var p=SPOTS.get(seed==42?0:1);var lev=level(name);
            for(boolean filling:new boolean[]{false,true}){
                var check=owner.checkStockBatch(List.of(p),0,lev,filling);
                check(check.same,"independent native CPU lane");
                var words=Arrays.stream(check.firstSums(0)).mapToObj(Integer::toUnsignedString).toList();
                eq("L "+scene+" "+check.wordsPerChunk+" "+String.join(",",words));
                realRows++;realWords+=2*check.wordsPerChunk;checkedRuns+=2;
            }
            scene++;
        }
        check(expected.readLine()==null,"trailing native reference");
        System.out.printf("%d native host trace rows, %d slice/pass launches, %d native-checked CPU result lanes, %d CPU runs, %d actual CPU words%n",
                lines,launches,realRows*64,checkedRuns,realWords);
    }
    public static void main(String[] args)throws Exception{
        if(args.length==2&&args[0].equals("--receipts")){receipts(Path.of(args[1]));return;}
        try(var input=args.length==1?Files.newInputStream(Path.of(args[0])):new GZIPInputStream(Objects.requireNonNull(
                NativeWorldgenBatchTest.class.getResourceAsStream("stock-worldgen-host-batch.tsv.gz")))){
            new NativeWorldgenBatchTest(input).run();
        }
    }
}
