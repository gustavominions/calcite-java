package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.util.*;

/** Native BossBars.fresh/load/take_save for a bounded canonical plaintext
 * bank with no saved players. Nothing is a live boss event or command. */
final class StockPlainBossBarsData {
    static final String KEY="data/minecraft/custom_boss_events.dat";
    private static final int MAX_BYTES=64<<10,MAX_ROWS=8;
    private static final Set<String> COLORS=Set.of("pink","blue","red","green","yellow","purple");
    private static final Set<String> OVERLAYS=Set.of("notched_6","notched_10","notched_12","notched_20");
    private static final ByteTag TRUE=new ByteTag((byte)1);
    private record Id(String namespace,String path){
        static Id canonical(String text)throws IOException{
            try{
                if(text.length()>256||!SavedIdentifierCodec.decode(text).equals(text))throw new IllegalArgumentException("noncanonical ID");
                int split=text.indexOf(':');return new Id(text.substring(0,split),text.substring(split+1));
            }catch(IllegalArgumentException invalid){throw new IOException("unsupported plaintext boss ID",invalid);}
        }
        // The actual native Identifier JavaHash, not String hash.
        @Override public int hashCode(){return 31*namespace.hashCode()+path.hashCode();}
        String key(){return namespace+":"+path;}
    }
    private record Bar(StringTag name,boolean visible,int value,int max,String color,String overlay,
                       boolean darkens,boolean music,boolean fog){
        CompoundTag pack(){
            // Native BossBar.pack field insertion and JavaHashMap order.
            var fields=new HashMap<String,Tag>();
            fields.put("Name",name);
            if(visible)fields.put("Visible",TRUE);
            if(value!=0)fields.put("Value",new IntTag(value));
            if(max!=100)fields.put("Max",new IntTag(max));
            if(!color.equals("white"))fields.put("Color",new StringTag(color));
            if(!overlay.equals("progress"))fields.put("Overlay",new StringTag(overlay));
            if(darkens)fields.put("DarkenScreen",TRUE);
            if(music)fields.put("PlayBossMusic",TRUE);
            if(fog)fields.put("CreateWorldFog",TRUE);
            return new CompoundTag(fields);
        }
        static Bar canonical(Tag t)throws IOException{
            if(!(t instanceof CompoundTag body))throw new IOException("unsupported plaintext boss row");
            var f=body.children();
            if(!(f.get("Name") instanceof StringTag name)||name.value().length()>1024
                    ||name.value().codePoints().anyMatch(c->c>=0xd800&&c<=0xdfff))
                throw new IOException("unsupported plaintext boss name");
            var row=new Bar(name,flag(f,"Visible"),integer(f,"Value",0),integer(f,"Max",100),
                    named(f,"Color","white",COLORS),named(f,"Overlay","progress",OVERLAYS),
                    flag(f,"DarkenScreen"),flag(f,"PlayBossMusic"),flag(f,"CreateWorldFog"));
            // Players, unknown fields, noncanonical explicit optional
            // defaults and compound/list/style names remain untouched.
            if(row.value<0||row.max<=0||!row.pack().equals(body))throw new IOException("noncanonical plaintext boss row");
            return row;
        }
        static boolean flag(Map<String,Tag> f,String key)throws IOException{
            Tag value=f.get(key);
            if(value==null)return false;
            if(!TRUE.equals(value))throw new IOException("unsupported plaintext boss flag");
            return true;
        }
        static int integer(Map<String,Tag> f,String key,int fallback)throws IOException{
            Tag value=f.get(key);
            if(value==null)return fallback;
            if(!(value instanceof IntTag n))throw new IOException("unsupported plaintext boss integer");
            return n.value();
        }
        static String named(Map<String,Tag> f,String key,String fallback,Set<String> choices)throws IOException{
            Tag value=f.get(key);
            if(value==null)return fallback;
            if(!(value instanceof StringTag s)||!choices.contains(s.value()))throw new IOException("unsupported plaintext boss enum");
            return s.value();
        }
    }
    private final CompoundTag saved;
    private boolean dirty;
    private StockPlainBossBarsData(CompoundTag saved,boolean dirty){this.saved=saved;this.dirty=dirty;}
    static StockPlainBossBarsData canonical(WorldTimeFiles.Image source)throws IOException{
        if(source.bytes()==null)return new StockPlainBossBarsData(new CompoundTag(Map.of()),true);
        if(source.bytes().length>MAX_BYTES)throw new IOException("plaintext boss bank exceeds bounded source");
        var doc=WorldTimeFiles.document(source);
        var raw=source.bytes();
        if(raw.length>=2&&(raw[0]&255)==31&&(raw[1]&255)==139)raw=AnvilCompression.GZIP.decompress(raw);
        // No duplicate or trailing bytes can disappear via decoded map
        // equality; only exact ordinary current NBT receives ownership.
        if(raw.length>MAX_BYTES||!Arrays.equals(raw,NbtCodec.writeNamed(doc))
                ||!doc.name().isEmpty()||!(doc.tag() instanceof CompoundTag root)
                ||!root.children().keySet().equals(Set.of("DataVersion","data"))
                ||!new IntTag(MinecraftProtocol.DATA_VERSION).equals(root.children().get("DataVersion"))
                ||!(root.children().get("data") instanceof CompoundTag data)||data.children().size()>MAX_ROWS)
            throw new IOException("unsupported plaintext boss saved envelope");
        // Native NBT parses the compound into JavaHashMap, loads by
        // Identifier hash, then emits a new String-keyed JavaHashMap.
        // At most eight rows keeps this in the simple native bucket scope.
        var input=new HashMap<String,Tag>();data.children().forEach(input::put);
        var loaded=new HashMap<Id,Bar>();
        for(var entry:input.entrySet())loaded.put(Id.canonical(entry.getKey()),Bar.canonical(entry.getValue()));
        var packed=new HashMap<String,Tag>();
        loaded.forEach((id,bar)->packed.put(id.key(),bar.pack()));
        var next=new CompoundTag(packed);
        if(!next.equals(data))throw new IOException("plaintext boss bank is not canonical");
        // Native positive load sets value/max and marks dirty; loaded
        // empty is clean. UUID/viewer/progress state never leaves storage.
        return new StockPlainBossBarsData(next,!packed.isEmpty());
    }
    boolean dirty(){return dirty;}
    CompoundTag pack(){return saved;}
    void checkpointed(){dirty=false;}
}
