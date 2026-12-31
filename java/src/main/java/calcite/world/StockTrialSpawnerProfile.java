package calcite.world;

import calcite.wire.NbtCodec.*;

/** Narrow read-only view of the two matching authored trial chamber holders.
 * Nothing here accepts custom configurations, entities or new registry data. */
public final class StockTrialSpawnerProfile {
    private final StockTrialSpawnerData.Row normal, ominous;
    private StockTrialSpawnerProfile(StockTrialSpawnerData.Row normal,StockTrialSpawnerData.Row ominous){
        this.normal=normal;this.ominous=ominous;
    }
    public static StockTrialSpawnerProfile named(CompoundTag saved){
        var f=saved.children();
        if(!(f.get("normal_config") instanceof StringTag n)||!(f.get("ominous_config") instanceof StringTag o)
                ||!n.value().endsWith("/normal")||!o.value().equals(n.value().substring(0,n.value().length()-6)+"ominous"))return null;
        return Pinned.profiles.get(n.value());
    }
    private static final class Pinned {
        static final java.util.Map<String,StockTrialSpawnerProfile> profiles=build();
        private static java.util.Map<String,StockTrialSpawnerProfile> build(){
            var rows=StockTrialSpawnerData.stock().rows();var out=new java.util.HashMap<String,StockTrialSpawnerProfile>();
            for(var e:rows.entrySet())if(e.getKey().endsWith("/normal")){
                var omen=rows.get(e.getKey().substring(0,e.getKey().length()-6)+"ominous");
                if(omen!=null)out.put(e.getKey(),new StockTrialSpawnerProfile(e.getValue(),omen));
            }
            return java.util.Map.copyOf(out);
        }
    }
    public boolean exactSpawn(Tag value){
        return value instanceof CompoundTag&&
                (normal.spawns().stream().anyMatch(s->s.data().equals(value))||
                 ominous.spawns().stream().anyMatch(s->s.data().equals(value)));
    }
    public boolean exactReward(Tag value){
        return value instanceof StringTag name&&
                (normal.loot().stream().anyMatch(s->s.id().equals(name.value()))||
                 ominous.loot().stream().anyMatch(s->s.id().equals(name.value())));
    }
    public boolean authenticOminousDispensing(){
        return ominous.ominousItems().equals("minecraft:spawners/trial_chamber/items_to_drop_when_ominous");
    }
    /** A tracked zombie from the same authored stock config. This is
     * only a current-resident lookup predicate, not a spawn registration. */
    public boolean tracksZombie(boolean omen){
        return (omen?ominous:normal).spawns().stream().anyMatch(s->
                s.data().children().get("entity") instanceof CompoundTag entity&&
                new StringTag("minecraft:zombie").equals(entity.children().get("id")));
    }
    public int ticksBetweenSpawn(boolean omen){return (omen?ominous:normal).ticksBetweenSpawn();}
    public int targetSimultaneous(boolean omen,int additional){
        var c=omen?ominous:normal;return (int)Math.floor(c.simultaneousMobs()+c.simultaneousAdded()*(float)additional);
    }
    public int targetTotal(boolean omen,int additional){
        var c=omen?ominous:normal;
        return (int)Math.floor(c.totalMobs()+c.totalAdded()*(float)additional);
    }
    /** Only the weighted authored holder list, never supplied SpawnData. */
    public int spawnWeight(boolean omen){
        int total=0;for(var entry:(omen?ominous:normal).spawns())total=Math.addExact(total,entry.weight());
        return total;
    }
    public CompoundTag spawnAt(boolean omen,int selection){
        if(selection<0)return null;
        for(var entry:(omen?ominous:normal).spawns())if((selection-=entry.weight())<0)return entry.data();
        return null;
    }
    public int rewardWeight(boolean omen){
        int total=0;for(var entry:(omen?ominous:normal).loot())total=Math.addExact(total,entry.weight());
        return total;
    }
    public String rewardAt(boolean omen,int selection){
        if(selection<0)return null;
        for(var entry:(omen?ominous:normal).loot())if((selection-=entry.weight())<0)return entry.id();
        return null;
    }
    public boolean hasSpawn(boolean omen){
        return (omen?ominous:normal).spawns().stream().anyMatch(s->s.weight()>0);
    }
}
