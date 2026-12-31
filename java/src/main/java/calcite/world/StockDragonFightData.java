package calcite.world;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import java.util.*;

/** Native world.dragon_fight's current saved data projection. No encounter,
 * entity, ticket, terrain or boss-event owner is supplied by this codec. */
public final class StockDragonFightData {
    private StockDragonFightData(){}
    private static final String DIAGNOSTIC="Failed to parse saved data for 'SavedDataType[minecraft:ender_dragon_fight]': ";
    private static final List<String> STAGES=List.of("start","preparing_to_summon_pillars","summoning_pillars","summoning_dragon","end");

    public record State(boolean scanning,boolean killed,boolean previouslyKilled,
                        Optional<String> respawnStage,int respawnTime,Optional<UUID> dragon,
                        Optional<BlockPos> exitPortal,List<Integer> gateways,List<UUID> respawnCrystals){
        public State{
            respawnStage=Objects.requireNonNull(respawnStage);dragon=Objects.requireNonNull(dragon);exitPortal=Objects.requireNonNull(exitPortal);
            gateways=List.copyOf(gateways);respawnCrystals=List.copyOf(respawnCrystals);
            if(respawnStage.isPresent()&&!STAGES.contains(respawnStage.orElseThrow()))throw new IllegalArgumentException("unknown respawn stage");
        }
        public boolean over(){return !scanning&&killed&&respawnStage.isEmpty();}

        /** Native packed projection, not an authorization to rewrite the
         * original file, which may hold unknown or partly readable data. */
        public CompoundTag packedProjection(){
            var fields=new HashMap<String,Tag>();
            fields.put("needs_state_scanning",flag(scanning));fields.put("dragon_killed",flag(killed));
            fields.put("previously_killed",flag(previouslyKilled));
            respawnStage.ifPresent(stage->fields.put("respawn_stage",new StringTag(stage)));
            fields.put("respawn_time",new IntTag(respawnTime));
            dragon.ifPresent(id->fields.put("dragon_uuid",idTag(id)));
            exitPortal.ifPresent(pos->fields.put("exit_portal_location",new IntArrayTag(new int[]{pos.x(),pos.y(),pos.z()})));
            if(!gateways.isEmpty())fields.put("gateways",new ListTag(3,gateways.stream().map(v->(Tag)new IntTag(v)).toList()));
            if(!respawnCrystals.isEmpty())fields.put("respawn_crystals",new ListTag(11,respawnCrystals.stream().map(id->(Tag)idTag(id)).toList()));
            return new CompoundTag(fields);
        }

        /** Native init's detached gateway order: keep any nonempty saved
         * order exactly, otherwise shuffle 0..19 with this world's seed.
         * This is not a gateway placement or mutable fight initialization. */
        public List<Integer> gatewayOrder(long seed){
            if(!gateways.isEmpty())return gateways;
            var order=new ArrayList<Integer>(20);for(int i=0;i<20;i++)order.add(i);
            var random=new WorldgenRandom.Legacy(seed);
            for(int i=order.size();i>1;i--)Collections.swap(order,i-1,random.nextInt(i));
            return List.copyOf(order);
        }
    }

    /** Original named source and raw physical bytes are retained alongside
     * the lenient native projection; unknown fields are not normalized on
     * disk and the typed result is never admitted as a live fight. */
    public static final class Snapshot{
        private final long seed;
        private final Named original;
        private final byte[] raw;
        private final State state;
        private final List<String> diagnostics;
        private Snapshot(long seed,Named original,byte[] raw,State state,List<String> diagnostics){
            this.seed=seed;this.original=original;this.raw=raw==null?null:raw.clone();this.state=state;
            this.diagnostics=List.copyOf(diagnostics);
        }
        public long seed(){return seed;}
        public Optional<Named> original(){return Optional.ofNullable(original);}
        public Optional<byte[]> rawImage(){return raw==null?Optional.empty():Optional.of(raw.clone());}
        public State state(){return state;}
        public List<String> diagnostics(){return diagnostics;}
        public List<Integer> gatewayOrder(){return state.gatewayOrder(seed);}
    }

    static Snapshot read(long seed,Named original,byte[] raw){
        if((original==null)!=(raw==null))throw new IllegalArgumentException("dragon fight source image differs");
        var problems=new ArrayList<String>();var state=defaults();
        if(original!=null){
            if(!(original.tag() instanceof CompoundTag root))throw new IllegalArgumentException("dragon fight root is not a compound");
            var data=root.children().get("data");
            if(data instanceof CompoundTag fields)state=decode(fields,problems);
            else problems.add("Not a map: "+(data==null?"null":ChunkSidecarNbt.render(data,false)));
        }
        return new Snapshot(seed,original,raw,state,problems.isEmpty()?List.of():List.of(DIAGNOSTIC+String.join("; ",problems)));
    }

    private static State defaults(){return new State(true,false,false,Optional.empty(),0,Optional.empty(),Optional.empty(),List.of(),List.of());}
    private static State decode(CompoundTag data,List<String> problems){
        var values=data.children();
        boolean scanning=readFlag(values,"needs_state_scanning",true,problems);
        boolean killed=readFlag(values,"dragon_killed",false,problems);
        boolean previously=readFlag(values,"previously_killed",false,problems);
        Optional<String> stage=Optional.empty();int time=0;
        if(values.containsKey("respawn_stage")){
            if(values.get("respawn_stage") instanceof StringTag value){
                if(STAGES.contains(value.value()))stage=Optional.of(value.value());else problems.add("Unknown element name: "+value.value());
            }else problems.add("Not a string");
        }
        if(values.containsKey("respawn_time")){
            var number=ChunkSidecarNbt.number(values.get("respawn_time"));
            if(number==null)problems.add("Not a number");else time=number.intValue();
        }
        // Opposite to the crystal list's resultOrPartial, these three
        // optional native fields silently discard any read problem.
        Optional<UUID> dragon=Optional.empty();Optional<BlockPos> portal=Optional.empty();
        if(values.containsKey("dragon_uuid")){
            var ints=ChunkSidecarNbt.fixedInts(values.get("dragon_uuid"),4);
            if(ints.error()==null)dragon=Optional.of(uuid(ints.numbers()));
        }
        if(values.containsKey("exit_portal_location")){
            var ints=ChunkSidecarNbt.fixedInts(values.get("exit_portal_location"),3);
            if(ints.error()==null){var p=ints.numbers();portal=Optional.of(new BlockPos(p[0],p[1],p[2]));}
        }
        var gateways=ints(values.get("gateways"));
        var crystals=new ArrayList<UUID>();
        if(values.containsKey("respawn_crystals")){
            var raw=values.get("respawn_crystals");var items=ChunkSidecarNbt.elements(raw);
            if(items==null)problems.add("Not a list: "+ChunkSidecarNbt.render(raw,false));
            else for(var item:items){
                var fixed=ChunkSidecarNbt.fixedInts(item,4);
                if(fixed.numbers()!=null)crystals.add(uuid(fixed.numbers()));
                if(fixed.error()!=null)problems.add(fixed.error());
            }
        }
        return new State(scanning,killed,previously,stage,time,dragon,portal,gateways,crystals);
    }
    private static boolean readFlag(Map<String,Tag> values,String key,boolean fallback,List<String> problems){
        if(!values.containsKey(key))return fallback;
        var number=ChunkSidecarNbt.number(values.get(key));
        if(number==null){problems.add("Not a number");return fallback;}
        return number.doubleValue()!=0.0;
    }
    private static List<Integer> ints(Tag tag){
        var rows=ChunkSidecarNbt.elements(tag);
        if(rows==null)return List.of();
        var out=new ArrayList<Integer>(rows.size());
        for(var row:rows){
            var number=ChunkSidecarNbt.number(row);if(number==null)return List.of();out.add(number.intValue());
        }
        return List.copyOf(out);
    }
    private static ByteTag flag(boolean value){return new ByteTag((byte)(value?1:0));}
    private static UUID uuid(int[] value){
        return new UUID((long)value[0]<<32|Integer.toUnsignedLong(value[1]),(long)value[2]<<32|Integer.toUnsignedLong(value[3]));
    }
    private static IntArrayTag idTag(UUID value){
        long high=value.getMostSignificantBits(),low=value.getLeastSignificantBits();
        return new IntArrayTag(new int[]{(int)(high>>>32),(int)high,(int)(low>>>32),(int)low});
    }
}
