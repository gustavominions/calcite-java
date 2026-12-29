package calcite.world;

import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Exact bounded known saved resident roster and native local clock bank.
 * Admission validates before the native-backed entity loader sees any row.
 * No new entity/transfer/despawn/merge capability is conferred by this owner. */
final class ManagedResidentBank {
    private ManagedResidentBank(){}
    private static final Set<String> ANIMALS=Set.of("minecraft:cow","minecraft:pig","minecraft:sheep","minecraft:mooshroom");
    private record Resident(String identity,String type,int age,int pickup,double x,double y,double z){}
    record Roster(String identity,Map<String,Resident> rows,Set<String> legacyItemIdentities){
        Roster{rows=Map.copyOf(rows);legacyItemIdentities=Set.copyOf(legacyItemIdentities);}
        void checkBudget()throws IOException{
            for(var r:rows.values())if(!ANIMALS.contains(r.type)&&r.age>5799)
                throw new IOException("private resident has insufficient remaining age budget");
        }
    }
    private static String hash(byte[] image){return SavedWorldWritePlan.digest(image);}
    // Java Map.of iteration order may change at process startup. The managed
    // owner identity is a content hash, never an iteration-order hash.
    private static Tag canonical(Tag tag){
        if(tag instanceof CompoundTag c){
            var sorted=new TreeMap<String,Tag>();c.children().forEach((k,v)->sorted.put(k,canonical(v)));
            return new CompoundTag(sorted);
        }
        if(tag instanceof ListTag l)return new ListTag(l.elementType(),l.elements().stream().map(ManagedResidentBank::canonical).toList());
        return tag;
    }
    static String digest(CompoundTag data)throws IOException{
        return hash(NbtCodec.writeNamed(new Named("",canonical(data))));
    }
    private static Set<String> legacyItemHashes(Map<String,Tag> stable)throws IOException{
        var out=new HashSet<String>();var names=List.of("UUID","Pos","Item");
        for(var first:names)for(var second:names)if(!first.equals(second)){
            var map=new LinkedHashMap<String,Tag>();map.put(first,stable.get(first));map.put(second,stable.get(second));
            for(var last:names)if(!first.equals(last)&&!second.equals(last))map.put(last,stable.get(last));
            out.add(hash(NbtCodec.writeNamed(new Named("",new CompoundTag(map)))));
        }
        return Set.copyOf(out);
    }
    private static int integer(Tag value,String name)throws IOException{
        Number n=ChunkSidecarNbt.number(value);
        if(n==null||n instanceof Float||n instanceof Double||n.longValue()<Integer.MIN_VALUE||n.longValue()>Integer.MAX_VALUE)
            throw new IOException("invalid resident "+name);
        return n.intValue();
    }
    private static boolean flag(Tag value){var n=ChunkSidecarNbt.number(value);return n!=null&&n.doubleValue()!=0;}
    static Roster roster(byte[] bytes,ChunkPos center)throws IOException{
        if(bytes==null)throw new IOException("private resident mode requires existing entity sidecar");
        var doc=EntityChunkData.readCurrent(center,(CompoundTag)NbtCodec.readNamed(bytes,NbtCodec.DEFAULT_LIMITS).tag());
        if(doc.placement()!=EntityChunkData.Placement.RIGHT||!doc.diagnostics().isEmpty()||doc.entities().isEmpty()||doc.entities().size()>8)
            throw new IOException("private mode requires 1..8 known existing residents");
        var rows=new TreeMap<String,Resident>();Set<String> legacy=Set.of();
        for(var body:doc.entities()){
            var f=body.children();
            if(!(f.get("id") instanceof StringTag type)||!flag(f.get("NoGravity"))
                    ||!(f.get("UUID") instanceof IntArrayTag uuid)||uuid.value().length!=4||
                    !(f.get("Pos") instanceof ListTag pos)||pos.elementType()!=6||pos.elements().size()!=3||
                    !(f.get("Motion") instanceof ListTag motion)||motion.elementType()!=6||motion.elements().size()!=3||
                    f.containsKey("Passengers")||f.containsKey("Owner")||f.containsKey("Thrower")||f.containsKey("Vehicle"))
                throw new IOException("private resident requires stationary owned no-gravity body");
            for(var v:motion.elements())if(((DoubleTag)v).value()!=0)throw new IOException("private resident motion must be zero");
            double x=((DoubleTag)pos.elements().get(0)).value(),y=((DoubleTag)pos.elements().get(1)).value(),z=((DoubleTag)pos.elements().get(2)).value();
            if(!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)||!ChunkPos.containing(x,z).equals(center)
                    ||y<8||y>248)throw new IOException("private resident outside exact center");
            var stable=new HashMap<String,Tag>();stable.put("UUID",uuid);stable.put("Pos",pos);
            int age,pickup=-1;
            if(type.value().equals("minecraft:item")){
                if(!(f.get("Item") instanceof CompoundTag item)||!(f.get("Age") instanceof ShortTag)||!(f.get("PickupDelay") instanceof ShortTag))
                    throw new IOException("invalid private stock item");
                var stack=StockItemData.fromSavedPlay(item);
                if(stack.status()!=StockItemData.Read.DecodedStatus.OK||stack.stack()==null)throw new IOException("unknown private item stack");
                stable.put("Item",item);if(doc.entities().size()==1)legacy=legacyItemHashes(stable);
                age=integer(f.get("Age"),"age");pickup=integer(f.get("PickupDelay"),"pickup delay");
                if(age<0||age>=5900||pickup<0)throw new IOException("private item timer outside bound");
            }else if(type.value().equals("minecraft:experience_orb")){
                int value=integer(f.get("Value"),"orb value"),count=f.containsKey("Count")?integer(f.get("Count"),"orb count"):1;
                if(value<=0||value>2477||count<=0||count>64)throw new IOException("invalid private orb");
                stable.put("id",type);stable.put("Value",new IntTag(value));stable.put("Count",new IntTag(count));age=integer(f.get("Age"),"orb age");
                if(age<0||age>=5900)throw new IOException("private orb age outside bound");
            }else if(ANIMALS.contains(type.value())){
                if(!flag(f.get("NoAI"))||!flag(f.get("PersistenceRequired"))||flag(f.get("AgeLocked"))||
                        f.containsKey("DeathTime")&&integer(f.get("DeathTime"),"death")!=0||
                        f.containsKey("InLove")&&integer(f.get("InLove"),"love")!=0||
                        f.containsKey("Brain")||f.containsKey("active_effects")||f.containsKey("equipment")||
                        !(f.get("Health") instanceof FloatTag health)||!Float.isFinite(health.value())||health.value()<=0)
                    throw new IOException("unsupported private active animal body");
                age=f.containsKey("Age")?integer(f.get("Age"),"growth age"):0;
                if(age<-24000||age>0||f.containsKey("ForcedAge")&&integer(f.get("ForcedAge"),"forced age")!=0)
                    throw new IOException("unsupported private animal growth state");
                stable.put("id",type);stable.put("Health",health);
            }else throw new IOException("unsupported private resident type "+type.value());
            String key=Arrays.toString(uuid.value());
            var identity=digest(new CompoundTag(stable));
            // Isolated dry fixture/owner: no merge, contact, mating or
            // cross-column movement can be admitted by this bounded roster.
            for(var other:rows.values()){
                double dx=x-other.x,dy=y-other.y,dz=z-other.z;
                if(dx*dx+dy*dy+dz*dz<9)throw new IOException("private residents are too close for isolated lifecycle");
            }
            if(rows.putIfAbsent(key,new Resident(identity,type.value(),age,pickup,x,y,z))!=null)throw new IOException("duplicate resident UUID");
        }
        String identity=rows.size()==1?rows.firstEntry().getValue().identity:
                hash(String.join("\n",rows.values().stream().map(Resident::identity).toList()).getBytes(StandardCharsets.US_ASCII));
        return new Roster(identity,rows,legacy);
    }
    static void forward(Roster before,Roster after)throws IOException{
        if(!before.identity.equals(after.identity)||!before.rows.keySet().equals(after.rows.keySet()))
            throw new IOException("private resident roster changed");
        for(var entry:before.rows.entrySet()){
            var a=entry.getValue();var b=after.rows.get(entry.getKey());
            if(!a.identity.equals(b.identity)||b.age<a.age||b.pickup>a.pickup||b.age-a.age>120)
                throw new IOException("stale or foreign private resident update");
        }
    }

    /** One native local world_border saved data envelope. The clock bank is
     * the only mutable field admitted here; sibling native settings remain exact. */
    record LocalClock(CompoundTag data,SavedWorldClocks clocks){
        CompoundTag stable(){
            var fields=new HashMap<>(data.children());
            var local=new HashMap<>(((CompoundTag)fields.get("calcite:world_settings")).children());
            local.remove("clocks");fields.put("calcite:world_settings",new CompoundTag(local));return new CompoundTag(fields);
        }
        private static final List<String> MOTION=List.of("size","lerp_time");
        CompoundTag stableBorder(){
            var fields=new HashMap<>(stable().children());for(String key:MOTION)fields.remove(key);
            return new CompoundTag(fields); // target and every local rule remain invariant
        }
        // The v2 adoption receipt excludes only fields the typed local
        // owner may actually edit. The ledger still binds all physical
        // bytes, including these overrides, at opening/commit/recovery.
        CompoundTag adoptionBasis(boolean moving){
            var fields=new HashMap<>((moving?stableBorder():stable()).children());
            var local=new HashMap<>(((CompoundTag)fields.get("calcite:world_settings")).children());
            for(String key:List.of("pvp","difficulty","spawning"))local.remove(key);
            if(local.get("weather") instanceof CompoundTag weather){
                var opaque=new HashMap<>(weather.children());
                for(String key:List.of("clear_weather_time","rain_time","thunder_time","raining","thundering"))opaque.remove(key);
                if(opaque.isEmpty())local.remove("weather");else local.put("weather",new CompoundTag(opaque));
            }
            fields.put("calcite:world_settings",new CompoundTag(local));return new CompoundTag(fields);
        }
        private static final List<String> GEOMETRY=List.of("center_x","center_z","size","lerp_time","lerp_target");
        CompoundTag adoptionBorderBasis(){
            var fields=new HashMap<>(adoptionBasis(false).children());
            GEOMETRY.forEach(fields::remove);return new CompoundTag(fields);
        }
        boolean geometryEquals(PreparedWorldBorder border){
            var packed=border.pack().children();
            for(String key:GEOMETRY)if(!packed.get(key).equals(data.children().get(key)))return false;
            return true;
        }
        CompoundTag withBorder(SavedWorldClocks next,PreparedWorldBorder border){
            var fields=new HashMap<>(with(next).children());var packed=border.pack().children();
            for(String key:GEOMETRY)fields.put(key,packed.get(key));
            return new CompoundTag(fields);
        }
        LocalClock withSettings(Map<String,Tag> changes){
            var fields=new HashMap<>(data.children());
            var local=new HashMap<>(((CompoundTag)fields.get("calcite:world_settings")).children());
            local.putAll(changes);fields.put("calcite:world_settings",new CompoundTag(local));return new LocalClock(new CompoundTag(fields),clocks);
        }
        Optional<PreparedOverworldEnvironment.Weather> weather(){
            var local=((CompoundTag)data.children().get("calcite:world_settings")).children();
            return Optional.ofNullable(local.get("weather")).map(SavedWorldWeather::load);
        }
        CompoundTag frozenWeather(int ticks,boolean raining)throws IOException{
            var local=((CompoundTag)data.children().get("calcite:world_settings")).children();
            var raw=local.get("weather");if(raw!=null&&!(raw instanceof CompoundTag))throw new IOException("noncanonical local weather");
            var fields=raw instanceof CompoundTag c?new LinkedHashMap<>(c.children()):new LinkedHashMap<String,Tag>();
            fields.putAll(SavedWorldWeather.pack(new PreparedOverworldEnvironment.Weather(raining?0:ticks,raining?ticks:0,raining?ticks:0,raining,false,true)).children());
            return new CompoundTag(fields);
        }
        PreparedWorldBorder border()throws IOException{
            var border=SavedWorldStart.readBorder(data);
            var settings=((CompoundTag)data.children().get("calcite:world_settings")).children();
            var pvp=ChunkSidecarNbt.number(settings.get("pvp"));
            var spawning=ChunkSidecarNbt.number(settings.get("spawning"));
            var difficulty=ChunkSidecarNbt.number(settings.get("difficulty"));
            if(pvp!=null)border.setPvp(pvp.doubleValue()!=0);
            if(spawning!=null)border.setSpawning(spawning.doubleValue()!=0);
            if(difficulty!=null&&difficulty.intValue()>=0&&difficulty.intValue()<=3)
                border.restoreDifficulty(calcite.wire.PlayJoinPackets.Difficulty.values()[difficulty.intValue()]);
            return border;
        }
        /** Native moving border receipt is typed and complete. Do not silently
         * normalize malformed geometry or an already-collapsed lerp. */
        PreparedWorldBorder canonicalBorder()throws IOException{
            var border=border();
            for(var entry:border.pack().children().entrySet())if(!entry.getValue().equals(data.children().get(entry.getKey())))
                throw new IOException("noncanonical private moving border field "+entry.getKey());
            return border;
        }
        boolean movingBorder()throws IOException{return canonicalBorder().lerpTime()>0;}
        CompoundTag with(SavedWorldClocks next,PreparedWorldBorder border,int turns)throws IOException{
            if(turns<0||turns>120)throw new IOException("private moving border turn count outside bound");
            var expected=canonicalBorder();for(int i=0;i<turns;i++)expected.tick();
            if(!expected.settings().equals(border.settings()))throw new IOException("private moving border turn differs from native owner");
            var fields=new HashMap<>(with(next).children());
            for(String key:MOTION)fields.put(key,border.pack().children().get(key));
            return new CompoundTag(fields);
        }
        boolean motionEquals(PreparedWorldBorder border){
            var packed=border.pack().children();
            for(String key:MOTION)if(!packed.get(key).equals(data.children().get(key)))return false;
            return true;
        }
        CompoundTag with(SavedWorldClocks next){
            var fields=new HashMap<>(data.children());
            var local=new HashMap<>(((CompoundTag)fields.get("calcite:world_settings")).children());
            local.put("clocks",next.pack());fields.put("calcite:world_settings",new CompoundTag(local));return new CompoundTag(fields);
        }
    }
    static LocalClock local(byte[] image)throws IOException{
        if(image==null)return null;
        var raw=AnvilCompression.GZIP.decompress(image);
        if(!(NbtCodec.readNamed(raw,NbtCodec.DEFAULT_LIMITS).tag() instanceof CompoundTag envelope)||
                !new IntTag(calcite.wire.MinecraftProtocol.DATA_VERSION).equals(envelope.children().get("DataVersion"))||
                !(envelope.children().get("data") instanceof CompoundTag data)||
                !(data.children().get("calcite:world_settings") instanceof CompoundTag local)||
                !(local.children().get("clocks") instanceof CompoundTag clocks))
            throw new IOException("private native local clock requires current explicit clock bank");
        try{return new LocalClock(data,SavedWorldClocks.load(Optional.of(clocks)));}
        catch(IllegalArgumentException bad){throw new IOException("invalid private local clocks",bad);}
    }
    static void forward(LocalClock before,LocalClock after,boolean borderMode)throws IOException{
        if(!borderMode){forward(before,after);return;}
        if(before==null||after==null||!before.stableBorder().equals(after.stableBorder()))
            throw new IOException("foreign private moving border settings");
        var border=before.canonicalBorder();after.canonicalBorder();
        var clocks=before.clocks;
        for(int i=0;i<=120;i++){
            if(after.motionEquals(border)&&(clocks.clocks().equals(after.clocks.clocks())||before.clocks.clocks().equals(after.clocks.clocks())))return;
            border.tick();clocks=clocks.tick(true,true);
        }
        throw new IOException("private moving border/clock advance differs from same native turn");
    }
    static void forward(LocalClock before,LocalClock after)throws IOException{
        if(before==null||after==null||!before.stable().equals(after.stable()))
            throw new IOException("foreign private local clock settings");
        var possible=before.clocks;
        for(int i=0;i<=120;i++){
            if(possible.clocks().equals(after.clocks.clocks()))return;
            possible=possible.tick(true,true);
        }
        throw new IOException("stale or unsupported private local clock advance");
    }
}
