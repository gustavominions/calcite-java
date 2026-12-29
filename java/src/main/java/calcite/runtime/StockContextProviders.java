package calcite.runtime;

import calcite.data.JsonReader;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.zip.CRC32;

/** Exact stock context provider facts, not a runtime provider interpreter.
 * The verified station archive reader checks all native codec rows before
 * publishing its catalog. Existing fuel and compost consumers use only
 * their already-supported stock names. */
final class StockContextProviders {
    private static final String INT="context_int_provider",FLOAT="context_float_provider";
    private static final String DATA="data/minecraft/",PREDICATE=DATA+"predicate/block/fast_cooking.json";
    private static final String FAST="minecraft:block/fast_cooking";
    private static final String TABLE="/calcite/runtime/stock-context-providers-26.4.1.tsv";
    private static final String TABLE_SHA="3a3f557bb5e291f973715e5d56621ae71623a6035600ae8bec1623781118f546";
    record Row(String group,String id,int bytes,String sha,String values,int normal,int fast,int compost) {
        Row(String group,String id,int bytes,String sha,String values){
            this(group,id,bytes,sha,values,number(values,0),number(values,1),
                    values.startsWith("compost:")?Integer.parseInt(values.substring(8)):-1);
        }
        private static int number(String values,int at){
            if(values.startsWith("compost:"))return -1;
            var v=values.split(",");
            if(v.length!=4||!v[1].equals(v[2])||!v[0].equals(v[3]))throw new IllegalArgumentException("stock context profile");
            return Integer.parseInt(v[at]);
        }
    }
    private record Summary(int entries,int bytes,String sha,long crc) {}
    private record Facts(Map<String,Row> ints,Map<String,Row> floats,Map<String,Summary> summaries,int predicateBytes,String predicateSha,int compostBytes,String compostSha) {}
    private static final Facts PINNED=pinned();
    private StockContextProviders(){}

    static OptionalInt compostWeight(String id){
        Row row=PINNED.ints().get(id);
        return row!=null&&row.compost()>=0?OptionalInt.of(row.compost()):OptionalInt.empty();
    }
    static int fuelAmount(String id,boolean fast){
        // Factors and compost providers are verified passive facts, not
        // additional fuel references accepted by the old station owner.
        if(!id.equals("minecraft:brewing/uses_default")&&!id.startsWith("minecraft:cooking/time_"))
            throw new IllegalStateException("unknown stock fuel provider "+id);
        Row row=PINNED.ints().get(id);
        if(row==null)throw new IllegalStateException("unknown stock fuel provider "+id);
        return value(row,fast);
    }
    static float fuelSpeed(String id,boolean fast){
        // Native ResolvableFloat's unknown-reference default is 1.0.
        // Do not activate internal factor IDs as new direct fuel references.
        if(!id.equals("minecraft:brewing/speed_default")&&!id.equals("minecraft:cooking/speed_default"))return 1f;
        var row=PINNED.floats().get(id);
        return Float.intBitsToFloat(value(row,fast));
    }
    private static int value(Row row,boolean fast){
        return fast?row.fast():row.normal();
    }
    static Collection<Row> rows(){
        var out=new ArrayList<>(PINNED.floats().values());out.addAll(PINNED.ints().values());return List.copyOf(out);
    }
    static int compostWitnessBytes(){return PINNED.compostBytes();}
    static String compostWitnessSha(){return PINNED.compostSha();}

    private static Facts pinned(){
        try(var input=Objects.requireNonNull(StockContextProviders.class.getResourceAsStream(TABLE))){
            byte[] data=input.readAllBytes();
            require(data.length<8192&&sha(data).equals(TABLE_SHA),"native stock provider facts pin");
            var ints=new TreeMap<String,Row>();var floats=new TreeMap<String,Row>();var sums=new HashMap<String,Summary>();
            int predicateBytes=0,compostBytes=0;String predicateSha=null,compostSha=null;
            for(String line:new String(data,StandardCharsets.US_ASCII).lines().toList()){
                String[] f=line.split("\\t",-1);
                switch(f[0]){
                    case "P" -> {require(f.length==3&&predicateSha==null,"predicate witness");predicateBytes=Integer.parseInt(f[1]);predicateSha=f[2];}
                    case "C" -> {require(f.length==3&&compostSha==null,"compost witness");compostBytes=Integer.parseInt(f[1]);compostSha=f[2];}
                    case "R" -> {
                        require(f.length==6,"provider row");
                        var target=f[1].equals(INT)?ints:f[1].equals(FLOAT)?floats:null;
                        require(target!=null&&target.put(f[2],new Row(f[1],f[2],Integer.parseInt(f[3]),f[4],f[5]))==null,"provider identity");
                    }
                    case "S" -> {require(f.length==6&&sums.put(f[1],new Summary(Integer.parseInt(f[2]),Integer.parseInt(f[3]),f[4],Long.parseLong(f[5])))==null,"registry witness");}
                    default -> throw new IOException("unknown native provider facts row");
                }
            }
            require(ints.size()==26&&floats.size()==4&&sums.size()==2&&predicateSha!=null&&compostSha!=null,"native provider counts");
            return new Facts(Collections.unmodifiableMap(ints),Collections.unmodifiableMap(floats),Map.copyOf(sums),predicateBytes,predicateSha,compostBytes,compostSha);
        }catch(IOException|IllegalArgumentException invalid){throw new IllegalStateException("invalid pinned stock context providers",invalid);}
    }

    /** Capture only these stock files inside the already authenticated
     * station bundle scan. No general registry, pack or callback input. */
    static boolean path(String path){
        return path.equals(PREDICATE)||path.endsWith(".json")&&(path.startsWith(DATA+INT+"/")||path.startsWith(DATA+FLOAT+"/"));
    }
    static final class Capture{
        private final Map<String,Tag> ints=new TreeMap<>(),floats=new TreeMap<>();
        private Tag predicate;
        void add(String path,byte[] bytes)throws IOException{
            Object input;
            try{input=JsonReader.parseTree(new String(bytes,StandardCharsets.UTF_8));}
            catch(IllegalArgumentException bad){throw new IOException("invalid verified stock context provider "+path,bad);}
            if(path.equals(PREDICATE)){
                require(predicate==null,"duplicate fast cooking predicate");
                predicate=fastCookingPredicate(input);return;
            }
            boolean floating=path.startsWith(DATA+FLOAT+"/");
            String group=floating?FLOAT:INT;
            String prefix=DATA+group+"/";
            require(path.startsWith(prefix)&&path.endsWith(".json"),"stock provider path");
            String id="minecraft:"+path.substring(prefix.length(),path.length()-5);
            var expected=floating?PINNED.floats():PINNED.ints();
            require(expected.containsKey(id),"unknown verified stock context provider "+id);
            Tag tag=read(id,input,floating);
            var target=floating?floats:ints;
            require(target.put(id,tag)==null,"duplicate stock context provider "+id);
        }
        void verify()throws IOException{
            require(predicate!=null,"missing stock fast cooking predicate");
            verifyBytes(predicate,PINNED.predicateBytes(),PINNED.predicateSha(),"fast cooking predicate");
            verifyGroup(INT,ints,PINNED.ints());
            verifyGroup(FLOAT,floats,PINNED.floats());
        }
        private static void verifyGroup(String group,Map<String,Tag> actual,Map<String,Row> expected)throws IOException{
            require(actual.keySet().equals(expected.keySet()),"stock provider names "+group);
            var w=new PacketWriter();
            w.string("minecraft",16).string(group,64).bool(false).varInt(actual.size());
            for(String id:actual.keySet())w.string("minecraft",16).string(id.substring(10),256).varInt(0);
            w.varInt(0).varInt(actual.size());
            for(var row:actual.entrySet()){
                Row expectedRow=expected.get(row.getKey());
                byte[] data=verifyBytes(row.getValue(),expectedRow.bytes(),expectedRow.sha(),row.getKey());
                w.byteArray(data,1<<20);
            }
            byte[] bytes=w.varInt(0).toByteArray();var crc=new CRC32();crc.update(bytes);
            Summary want=PINNED.summaries().get(group);
            require(want.entries()==actual.size()&&want.bytes()==bytes.length&&want.sha().equals(sha(bytes))&&want.crc()==crc.getValue(),"stock provider native registry "+group);
        }
    }

    private static byte[] verifyBytes(Tag value,int length,String expected,String what)throws IOException{
        byte[] data=NbtCodec.writeNetwork(value);
        require(data.length==length&&sha(data).equals(expected),"native stock provider codec "+what+" got "+data.length+"/"+sha(data));return data;
    }
    private static Tag read(String id,Object input,boolean floating)throws IOException{
        if(input instanceof JsonReader.NumberToken n){
            if(floating){float v=Float.parseFloat(n.text());require(Float.isFinite(v),"stock float");return new FloatTag(v);}
            return new IntTag(integer(input));
        }
        if(id.startsWith("minecraft:compostable/"))return compost(input);
        if(floating)return conditional(input,true);
        var m=map(input,"type","left","right");
        require("minecraft:div".equals(m.get("type")),"stock fuel quotient");
        return compound("left",new IntTag(integer(m.get("left"))),"right",conditional(m.get("right"),false),"type",new StringTag("minecraft:div"));
    }
    private static CompoundTag conditional(Object input,boolean floating)throws IOException{
        var m=map(input,"type","condition","on_true","on_false");
        require("minecraft:conditional".equals(m.get("type"))&&FAST.equals(m.get("condition")),"stock fast provider");
        String suffix=floating?"speed_multiplier":"burn_time_reduction_factor";
        String yes="minecraft:cooking/fast_"+suffix,no="minecraft:cooking/normal_"+suffix;
        require(yes.equals(m.get("on_true"))&&no.equals(m.get("on_false")),"verified fast provider references");
        return compound("condition",new StringTag(FAST),"on_true",new StringTag(yes),"on_false",new StringTag(no),"type",new StringTag("minecraft:conditional"));
    }
    private static CompoundTag compost(Object input)throws IOException{
        var m=map(input,"type","cases","default");
        require("minecraft:number_dispatcher".equals(m.get("type")),"stock compost dispatcher");
        var cases=list(m.get("cases"),1);
        var one=map(cases.getFirst(),"condition","value");
        require(integer(one.get("value"))==1,"stock compost empty value");
        var when=compound("condition",block(one.get("condition"),true),"value",new IntTag(1));
        var fallback=map(m.get("default"),"type","distribution");
        require("minecraft:weighted_list".equals(fallback.get("type")),"stock compost weighted list");
        var weights=list(fallback.get("distribution"),2);var out=new ArrayList<Tag>();int sum=0;
        for(int i=0;i<2;i++){
            var row=map(weights.get(i),"data","weight");int data=integer(row.get("data")),weight=integer(row.get("weight"));
            require(data==1-i&&weight>0&&weight<100,"stock compost weight");sum+=weight;
            out.add(compound("data",new IntTag(data),"weight",new IntTag(weight)));
        }
        require(sum==100,"stock compost distribution");
        var weighted=compound("distribution",new ListTag(10,out),"type",new StringTag("minecraft:weighted_list"));
        return compound("cases",new ListTag(10,List.of(when)),"default",weighted,"type",new StringTag("minecraft:number_dispatcher"));
    }
    /** The same verified stock predicate is also an actual loot registry row. */
    static CompoundTag fastCookingPredicate(Object input)throws IOException{return block(input,false);}
    private static CompoundTag block(Object input,boolean empty)throws IOException{
        var m=empty?map(input,"type","blocks","state"):map(input,"type","blocks");
        require("minecraft:match_block".equals(m.get("type")),"stock block predicate");
        if(empty){
            require("minecraft:composter".equals(m.get("blocks"))&&"0".equals(map(m.get("state"),"level").get("level")),"stock empty composter");
            return compound("blocks",new StringTag("minecraft:composter"),"state",compound("level",new StringTag("0")),"type",new StringTag("minecraft:match_block"));
        }
        var names=list(m.get("blocks"),2);
        require(names.equals(List.of("minecraft:smoker","minecraft:blast_furnace")),"stock fast cooking block set");
        return compound("blocks",new ListTag(8,List.of(new StringTag("minecraft:smoker"),new StringTag("minecraft:blast_furnace"))),"type",new StringTag("minecraft:match_block"));
    }
    private static CompoundTag compound(Object... fields){
        var out=new HashMap<String,Tag>();
        for(int i=0;i<fields.length;i+=2)out.put((String)fields[i],(Tag)fields[i+1]);
        return new CompoundTag(out);
    }
    private static Map<?,?> map(Object input,String... keys)throws IOException{
        if(!(input instanceof Map<?,?> m)||!m.keySet().equals(Set.of(keys)))throw new IOException("unsupported verified stock context provider fields");
        return m;
    }
    private static List<?> list(Object input,int count)throws IOException{
        if(!(input instanceof List<?> l)||l.size()!=count)throw new IOException("invalid stock provider list");return l;
    }
    private static int integer(Object input)throws IOException{
        if(!(input instanceof JsonReader.NumberToken n))throw new IOException("invalid stock provider integer");
        try{return Integer.parseInt(n.text());}catch(NumberFormatException bad){throw new IOException("invalid stock provider integer",bad);}
    }
    private static String sha(byte[] bytes){
        try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
        catch(NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }
    private static void require(boolean valid,String why)throws IOException{if(!valid)throw new IOException(why);}
}
