package calcite.world;

import calcite.test.StandaloneSkip;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** Native CAL-1819 Texts, through the actual authenticated stock language owner. */
public final class PackedStockLanguageTest {
    private static volatile long sink;
    private record Reference(byte[] ends,byte[] texts,List<Map.Entry<String,String>> rows){}
    private static byte[] utf8(String value){return value.getBytes(StandardCharsets.UTF_8);}
    private static Reference reference(Map<String,String> words)throws IOException{
        var rows=new ArrayList<>(words.entrySet());
        rows.sort((a,b)->Arrays.compareUnsigned(utf8(a.getKey()),utf8(b.getKey())));
        var payload=new ByteArrayOutputStream();
        var ends=ByteBuffer.allocate(rows.size()*8).order(ByteOrder.LITTLE_ENDIAN);
        for(var row:rows){
            payload.write(utf8(row.getKey()));ends.putInt(payload.size());
            payload.write(utf8(row.getValue()));ends.putInt(payload.size());
        }
        return new Reference(ends.array(),payload.toByteArray(),rows);
    }
    public static void main(String[] args)throws Exception{
        String env=System.getenv("CALCITE_TEST_SERVER_JAR");
        if(env==null){StandaloneSkip.missing("CALCITE_TEST_SERVER_JAR");return;}
        boolean baseline=Arrays.asList(args).contains("baseline");
        var oracle=baseline?EnvironmentOracle.open(Path.of(env),true):EnvironmentOracle.openPackedLanguage(Path.of(env));
        var words=oracle.language();
        if(Arrays.asList(args).contains("--bench")){bench(words);System.out.println("ok");return;}
        if(baseline)check(!(words instanceof PackedStockLanguage),"default stock owner changed representation");
        var ref=reference(words);
        if(!baseline){
            check(words instanceof PackedStockLanguage,"actual stock language not packed");
            var packed=(PackedStockLanguage)words;
            check(Arrays.equals(packed.littleEndianEnds(),ref.ends)&&Arrays.equals(packed.textBytes(),ref.texts),
                    "native alternating byte layout");
            check(PackedStockLanguage.retain(words)==words,"trusted immutable owner copied");
            check(new ArrayList<>(words.entrySet()).equals(ref.rows),"native sorted entry order");
            byte[] copy=packed.textBytes();copy[0]^=1;
            check(Arrays.equals(packed.textBytes(),ref.texts),"private backing exposed");
        }
        for(var row:ref.rows){
            check(words.containsKey(row.getKey())&&Objects.equals(words.get(row.getKey()),row.getValue()),"lookup "+row.getKey());
        }
        for(String absent:List.of("","a","\u0000","absent.candidate.2026","\uD83D\uDE00","bad\uD800")){
            check(!words.containsKey(absent)&&words.get(absent)==null&&words.getOrDefault(absent,absent).equals(absent),
                    "unknown key fallback");
        }
        try(var pool=Executors.newFixedThreadPool(4)){
            var tasks=new ArrayList<Future<Integer>>();
            for(int i=0;i<4;i++)tasks.add(pool.submit(()->{
                int n=0;for(var row:ref.rows){check(row.getValue().equals(words.get(row.getKey())),"concurrent translation");n++;}
                return n;
            }));
            for(var f:tasks)check(f.get(30,TimeUnit.SECONDS)==words.size(),"concurrent count");
        }
        reject(()->words.put("edited","changed"));reject(()->words.clear());reject(()->words.remove("absent"));
        reject(()->words.computeIfAbsent("absent",k->"changed"));
        reject(()->words.entrySet().iterator().next().setValue("changed"));
        if(!baseline){
            reject(()->words.keySet().remove("absent"));reject(()->words.values().remove("absent"));
        }
        var mutable=new HashMap<>(Map.of("key","before"));var generic=PackedStockLanguage.retain(mutable);
        mutable.put("key","after");check(generic.get("key").equals("before"),"generic map no longer copied");
        // Native byte lexical order differs from UTF-16 order for these keys.
        var synthetic=PackedStockLanguage.ofVerified(Map.of("","empty","a","","é","accent","\uE000","BMP","😀","astral"));
        check(new ArrayList<>(synthetic.keySet()).equals(List.of("","a","é","\uE000","😀")),"unsigned UTF-8 lexical order");
        check(synthetic.containsKey("a")&&synthetic.get("a").isEmpty()&&synthetic.get("😀").equals("astral")
                &&synthetic.get("\uD83D")==null,"Unicode exactness");
        try{PackedStockLanguage.ofVerified(Map.of("bad","\uD800"));throw new AssertionError("invalid UTF16 packed");}
        catch(IOException expected){}
        var hash=MessageDigest.getInstance("SHA-256");hash.update(ref.ends);hash.update(ref.texts);
        String digest=HexFormat.of().formatHex(hash.digest());
        check(words.size()==8281&&ref.ends.length==66248&&ref.texts.length==446062
                &&digest.equals("147462f52479f810460a29837a8a0878f8279ac0a6cdd59b6eeafa061127ca75"),"pinned native language format");
        calcite.plugin.CalciteV1TextPlainTest.verify(words);
        calcite.oracle.TextTranslationOracleTest.verify(words);
        System.out.println("CAL-1819 "+(baseline?"baseline":"packed")+": "+words.size()+" exact keys/values, "
                +ref.ends.length+" ends bytes + "+ref.texts.length+" UTF-8 bytes, "+(4L*words.size())
                +" concurrent exact reads, fallback & Unicode/immutability; native format SHA-256 "+digest);
    }
    private static void reject(Runnable work){
        try{work.run();throw new AssertionError("immutable language mutation accepted");}
        catch(UnsupportedOperationException expected){}
    }
    private static void check(boolean yes,String detail){if(!yes)throw new AssertionError(detail);}
    // Separate same-workload allocation measurement; not a server or boot-cache benchmark.
    private static void bench(Map<String,String> words){
        var keys=words.keySet().stream().sorted().toArray(String[]::new);
        for(int i=0;i<10;i++)run(words,keys,1);
        var mx=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        long thread=Thread.currentThread().threadId();
        if(!mx.isThreadAllocatedMemorySupported())throw new AssertionError("allocation counter unavailable");
        if(!mx.isThreadAllocatedMemoryEnabled())mx.setThreadAllocatedMemoryEnabled(true);
        long allocated=mx.getThreadAllocatedBytes(thread),start=System.nanoTime();
        run(words,keys,40);
        long wall=System.nanoTime()-start;allocated=mx.getThreadAllocatedBytes(thread)-allocated;
        System.out.printf(Locale.ROOT,"kind=%s lookups=%d allocation=%d elapsed-ms=%.3f checksum=%d%n",
                words.getClass().getSimpleName(),40L*keys.length,allocated,wall/1e6,sink);
    }
    private static void run(Map<String,String> words,String[] keys,int rounds){
        long sum=0;
        for(int r=0;r<rounds;r++)for(String key:keys){
            String value=words.get(key);
            sum+=value.length();if(!value.isEmpty())sum+=value.charAt(0)+value.charAt(value.length()-1);
        }
        sink=sum;
    }
}
