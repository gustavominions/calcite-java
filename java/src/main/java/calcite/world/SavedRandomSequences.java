package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.random.RandomGenerator;
import java.util.regex.Pattern;

/** Stock unkeyed RandomSequences, with the original two-word Xoroshiro state. */
public final class SavedRandomSequences {
    private static final Pattern ID=Pattern.compile("[a-z0-9_.-]+:[a-z0-9_./-]+");
    private static final long GOLDEN=-7046029254386353131L,SILVER=7640891576956012809L;
    private final long worldSeed;
    private Map<String,WorldgenRandom.Xoroshiro> values=new HashMap<>();
    private int salt;
    private boolean includeWorldSeed=true,includeSequenceId=true,dirty;
    private SavedRandomSequences(long worldSeed){this.worldSeed=worldSeed;}
    public static SavedRandomSequences load(long seed,Optional<CompoundTag> saved) {
        return load(seed,saved,message->System.getLogger(SavedRandomSequences.class.getName())
                .log(System.Logger.Level.WARNING,message));
    }

    // RandomSequences.CODEC.resultOrPartial: a malformed optional field or an
    // individual bad map row does not discard the other persisted RNG states.
    // The caller still owns the original physical image and dirty publication.
    static SavedRandomSequences load(long seed,Optional<CompoundTag> saved,Consumer<String> log) {
        var out=new SavedRandomSequences(seed);
        if(saved.isEmpty()){out.dirty=true;return out;}
        var data=saved.orElseThrow();
        var fields=data.children();
        var errors=new ArrayList<String>();
        var salt=ChunkSidecarNbt.number(fields.get("salt"));
        boolean whole=salt!=null;
        if(salt!=null)out.salt=salt.intValue();
        else errors.add(fields.containsKey("salt")?"Not a number":missing(data,"salt"));
        out.includeWorldSeed=optionalFlag(fields,"include_world_seed",errors);
        out.includeSequenceId=optionalFlag(fields,"include_sequence_id",errors);
        if(fields.get("sequences") instanceof CompoundTag rows) {
            // NBT's native decoded compounds iterate the JavaHashMap buckets,
            // not the physical tag order. Alias duplicates keep the first
            // successfully decoded row in that order.
            var sourceRows=new HashMap<String,Tag>();
            rows.children().forEach(sourceRows::put);
            var missed=new HashMap<String,Tag>();
            var rowErrors=new ArrayList<String>();
            for(var row:sourceRows.entrySet()) {
                String name=null,error=null;
                try{name=savedName(row.getKey());}
                catch(IllegalArgumentException invalid){error=invalid.getMessage();}
                var source=source(row.getValue());
                if(name!=null&&source.random()!=null) {
                    if(out.values.putIfAbsent(name,source.random())!=null)
                        error="Duplicate entry for key: '"+name+"'";
                    else error=source.error();
                } else if(source.error()!=null)
                    error=error==null?source.error():source.error()+"; "+error;
                if(error!=null){missed.put(row.getKey(),row.getValue());rowErrors.add(error);}
            }
            if(!rowErrors.isEmpty())errors.add(String.join("; ",rowErrors.reversed())
                    +" missed input: "+render(new CompoundTag(missed)));
        } else {
            whole=false;
            errors.add(fields.containsKey("sequences")?"Not a map: "+render(fields.get("sequences")):
                    missing(data,"sequences"));
        }
        if(!errors.isEmpty())log.accept("Failed to parse saved data for 'SavedDataType[minecraft:random_sequences]': "
                +String.join("; ",errors.reversed()));
        if(!whole){out=new SavedRandomSequences(seed);out.dirty=true;}
        return out;
    }

    private static String render(Tag data){return ChunkSidecarNbt.render(data,false);}
    private static String missing(CompoundTag data,String field){
        return "No key "+field+" in MapLike["+render(data)+"]";
    }
    private static boolean optionalFlag(Map<String,Tag> fields,String key,List<String> errors){
        var tag=fields.get(key);
        if(tag==null)return true;
        var value=ChunkSidecarNbt.number(tag);
        if(value==null){errors.add("Not a number");return true;}
        return value.doubleValue()!=0.0d;
    }
    private record Source(WorldgenRandom.Xoroshiro random,String error){}
    private static Source source(Tag value){
        if(!(value instanceof CompoundTag row))return new Source(null,"Not a map: "+render(value));
        var stream=row.children().get("source");
        if(stream==null)return new Source(null,missing(row,"source"));
        // Native NbtOps.getLongStream uses number_long (truncate, NOT
        // NumericTag.longValue floor). A long list with an invalid tail is
        // wholly invalid even when its first two elements were numbers.
        int size;
        long lo=0,hi=0;
        switch(stream){
            case LongArrayTag longs -> {
                var items=longs.value();size=items.length;
                if(size>=2){lo=items[0];hi=items[1];}
            }
            case IntArrayTag ints -> {
                var items=ints.value();size=items.length;
                if(size>=2){lo=items[0];hi=items[1];}
            }
            case ByteArrayTag bytes -> {
                var items=bytes.value();size=items.length;
                if(size>=2){lo=items[0];hi=items[1];}
            }
            case ListTag list -> {
                size=list.elements().size();
                for(int i=0;i<size;i++){
                    var n=ChunkSidecarNbt.number(ChunkSidecarNbt.item(list,i));
                    if(n==null)return new Source(null,"Some elements are not longs: "+render(stream));
                    if(i==0)lo=n.longValue();else if(i==1)hi=n.longValue();
                }
            }
            default -> {return new Source(null,"Not a list");}
        }
        var random=size>=2?WorldgenRandom.Xoroshiro.of(lo,hi):null;
        return new Source(random,size==2?null:"Input is not a list of 2 longs");
    }

    // The saved Identifier codec admits an empty path and rejects namespace
    // "..". Keep this independent of the preexisting command-name projection.
    private static String savedName(String id){
        int colon=id.indexOf(':');
        String namespace=colon<=0?"minecraft":id.substring(0,colon);
        String path=colon<0?id:id.substring(colon+1);
        String whole=namespace+":"+path;
        String error=namespace.equals("..")||!namespace.matches("[a-z0-9_.-]+")?
                "Non [a-z0-9_.-] character in namespace of identifier: ":
                !path.matches("[a-z0-9/._-]*")?"Non [a-z0-9/._-] character in path of location: ":null;
        if(error==null)return whole;
        throw new IllegalArgumentException("Not a valid resource location: "+id+" "+escaped(error+whole));
    }
    private static String escaped(String text){
        var out=new StringBuilder();
        for(char c:text.toCharArray())switch(c){
            case '"' -> out.append('\\').append('"');
            case '\\' -> out.append("\\\\");
            case '\b' -> out.append("\\b");
            case '\f' -> out.append("\\f");
            case '\n' -> out.append("\\n");
            case '\r' -> out.append("\\r");
            case '\t' -> out.append("\\t");
            default -> {
                if(c<32||c>127)out.append(String.format("\\u%04X",(int)c));
                else out.append(c);
            }
        }
        return out.toString();
    }
    public static String canonical(String id) {
        int colon=id.indexOf(':');
        String whole=colon<0?"minecraft:"+id:colon==0?"minecraft"+id:id;
        if(!ID.matcher(whole).matches())throw new IllegalArgumentException("invalid sequence ID");
        return whole;
    }
    private static long mix(long v) {
        v=(v^(v>>>30))*-4658895280553007687L;
        v=(v^(v>>>27))*-7723592293110705685L;
        return v^(v>>>31);
    }
    private WorldgenRandom.Xoroshiro made(String name,int salt,boolean world,boolean named) {
        long unmixed=((world?worldSeed:0L)^(long)salt)^SILVER;
        long lo=unmixed,hi=unmixed+GOLDEN;
        if(named) {
            try {
                var hash=ByteBuffer.wrap(MessageDigest.getInstance("MD5").digest(name.getBytes(StandardCharsets.UTF_8)));
                lo^=hash.getLong();hi^=hash.getLong();
            } catch(NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}
        }
        return WorldgenRandom.Xoroshiro.of(mix(lo),mix(hi));
    }
    private WorldgenRandom.Xoroshiro sequence(String name) {
        return values.computeIfAbsent(canonical(name),n->made(n,salt,includeWorldSeed,includeSequenceId));
    }
    public void ensure(String name) { sequence(name); }
    public int draw(String name,int bound) {
        if(bound<=0)throw new IllegalArgumentException("invalid random bound");
        int value=sequence(name).nextInt(bound);dirty=true;return value;
    }
    public <T> T withSequence(String name,Function<RandomGenerator,T> use) {
        var loan=new SequenceLoan(sequence(name));
        try{return use.apply(loan);}
        finally{loan.active=false;}
    }
    private final class SequenceLoan implements RandomGenerator {
        private final WorldgenRandom.Xoroshiro source;
        private boolean active=true;
        private SequenceLoan(WorldgenRandom.Xoroshiro source){this.source=source;}
        private WorldgenRandom.Xoroshiro drawing(){
            if(!active)throw new IllegalStateException("random sequence loan ended");
            dirty=true;return source;
        }
        @Override public long nextLong(){return drawing().nextLong();}
        @Override public int nextInt(){return drawing().nextInt();}
        @Override public int nextInt(int bound){
            if(bound<=0)throw new IllegalArgumentException("invalid random bound");
            return drawing().nextInt(bound);
        }
        @Override public float nextFloat(){return drawing().nextFloat();}
        @Override public double nextDouble(){return drawing().nextDouble();}
        @Override public boolean nextBoolean(){return drawing().nextBoolean();}
        @Override public double nextGaussian(){return drawing().nextGaussian();}
    }
    public void reset(String name) {
        name=canonical(name);values.put(name,made(name,salt,includeWorldSeed,includeSequenceId));
    }
    public void reset(String name,int salt,boolean world,boolean named) {
        name=canonical(name);values.put(name,made(name,salt,world,named));
    }
    public void defaults(int salt,boolean world,boolean named) {
        this.salt=salt;includeWorldSeed=world;includeSequenceId=named;
    }
    public int clear(){int size=values.size();values=new HashMap<>();return size;}
    public boolean dirty(){return dirty;}
    public void checkpointed(){dirty=false;}
    public CompoundTag packed(){
        var root=new HashMap<String,Tag>();
        root.put("salt",new IntTag(salt));
        if(!includeWorldSeed)root.put("include_world_seed",new ByteTag((byte)0));
        if(!includeSequenceId)root.put("include_sequence_id",new ByteTag((byte)0));
        var rows=new HashMap<String,Tag>();
        for(var value:values.entrySet()) {
            var random=value.getValue();
            rows.put(value.getKey(),new CompoundTag(Map.of("source",new LongArrayTag(new long[]{random.lowState(),random.highState()}))));
        }
        root.put("sequences",new CompoundTag(rows));
        return new CompoundTag(root);
    }
}
