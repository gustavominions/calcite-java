package calcite.world;

import calcite.wire.NbtCodec.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/** Stock unkeyed RandomSequences, with the original two-word Xoroshiro state. */
public final class SavedRandomSequences {
    private static final long GOLDEN=-7046029254386353131L,SILVER=7640891576956012809L;
    private final long worldSeed;
    private final Map<String,WorldgenRandom.Xoroshiro> values=new LinkedHashMap<>();
    private int salt;
    private boolean includeWorldSeed=true,includeSequenceId=true,dirty;
    private SavedRandomSequences(long worldSeed){this.worldSeed=worldSeed;}
    public static SavedRandomSequences load(long seed,Optional<CompoundTag> saved) {
        var out=new SavedRandomSequences(seed);
        if(saved.isEmpty()){out.dirty=true;return out;}
        var data=saved.orElseThrow().children();
        out.salt=number(data.get("salt")).intValue();
        out.includeWorldSeed=flag(data.get("include_world_seed"));
        out.includeSequenceId=flag(data.get("include_sequence_id"));
        if(!(data.get("sequences") instanceof CompoundTag rows))throw new IllegalArgumentException("invalid random sequences");
        for(var row:rows.children().entrySet()) {
            if(!(row.getValue() instanceof CompoundTag entry))throw new IllegalArgumentException("invalid random sequence row");
            var source=entry.children().get("source");
            long[] state;
            if(source instanceof LongArrayTag longs)state=longs.value();
            else if(source instanceof IntArrayTag ints)state=java.util.Arrays.stream(ints.value()).asLongStream().toArray();
            else if(source instanceof ByteArrayTag bytes) {
                var b=bytes.value();state=new long[b.length];for(int i=0;i<b.length;i++)state[i]=b[i];
            } else if(source instanceof ListTag list)state=list.elements().stream().mapToLong(t->number(t).longValue()).toArray();
            else throw new IllegalArgumentException("invalid random sequence state");
            if(state.length<2)throw new IllegalArgumentException("random sequence state too short");
            String key=canonical(row.getKey());
            if(out.values.putIfAbsent(key,WorldgenRandom.Xoroshiro.of(state[0],state[1]))!=null)
                throw new IllegalArgumentException("duplicate random sequence");
        }
        return out;
    }
    private static boolean flag(Tag data){return data==null||number(data).doubleValue()!=0;}
    private static Number number(Tag tag){
        return switch(tag) {
            case ByteTag n->n.value();case ShortTag n->n.value();case IntTag n->n.value();
            case LongTag n->n.value();case FloatTag n->n.value();case DoubleTag n->n.value();
            case null,default->throw new IllegalArgumentException("invalid random sequence number");
        };
    }
    public static String canonical(String id) {
        int colon=id.indexOf(':');
        String whole=colon<0?"minecraft:"+id:colon==0?"minecraft"+id:id;
        if(!whole.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))throw new IllegalArgumentException("invalid sequence ID");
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
    public void ensure(String name) {
        String key=canonical(name);
        values.computeIfAbsent(key,n->made(n,salt,includeWorldSeed,includeSequenceId));
    }
    public int draw(String name,int bound) {
        if(bound<=0)throw new IllegalArgumentException("invalid random bound");
        String key=canonical(name);ensure(key);
        int value=values.get(key).nextInt(bound);dirty=true;return value;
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
    public int clear(){int size=values.size();values.clear();return size;}
    public boolean dirty(){return dirty;}
    public void checkpointed(){dirty=false;}
    public CompoundTag packed(){
        var root=new LinkedHashMap<String,Tag>();
        root.put("salt",new IntTag(salt));
        if(!includeWorldSeed)root.put("include_world_seed",new ByteTag((byte)0));
        if(!includeSequenceId)root.put("include_sequence_id",new ByteTag((byte)0));
        var rows=new LinkedHashMap<String,Tag>();
        for(var value:values.entrySet()) {
            var random=value.getValue();
            rows.put(value.getKey(),new CompoundTag(Map.of("source",new LongArrayTag(new long[]{random.lowState(),random.highState()}))));
        }
        root.put("sequences",new CompoundTag(rows));
        return new CompoundTag(root);
    }
}
