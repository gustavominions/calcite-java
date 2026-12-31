package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.SavedRandomSequences;
import calcite.world.StockTrialSpawnerProfile;
import java.io.IOException;
import java.util.*;
import java.util.function.BooleanSupplier;

/** The already-held named stock trial spawner's bounded server turns.
 * Native world/trial_spawner.calx and server/network.calx trial_step.
 * No new mob spawn, player detection, or arbitrary saved/guest loot owner. */
final class LiveStockTrialSpawners {
    private static final String KIND="minecraft:trial_spawner", STATE="trial_spawner_state";
    private static final String ACTIVE="active", WAIT="waiting_for_players", WAIT_REWARD="waiting_for_reward_ejection",
            EJECT="ejecting_reward", COOL="cooldown", INACTIVE="inactive";
    private static final String[] DATA={"registered_players","current_mobs","cooldown_ends_at",
            "next_mob_spawns_at","total_mobs_spawned","spawn_data","ejecting_loot_table"};
    private static final Set<String> FIELDS=Set.of("id","x","y","z","keepPacked","components",
            "normal_config","ominous_config","registered_players","current_mobs","cooldown_ends_at",
            "next_mob_spawns_at","total_mobs_spawned","spawn_data","ejecting_loot_table");
    private static final long LENGTH=36000;
    private final LivePlayWorld world;
    private final TicketedStockLevel level;
    private final LiveBlockUpdates blocks;
    private final LiveFluidWorld fluids;
    private final BooleanSupplier canSpawn;
    private final LiveBlockPublications output;
    private final String dimension;
    private StockBlockLoot dispensingLoot,rewardLoot;
    private LiveItemEntities rewardItems;
    void rewardItems(LiveItemEntities owner){
        if(rewardItems!=null)throw new IllegalStateException("trial reward already bound");
        rewardItems=Objects.requireNonNull(owner);
    }
    private java.util.function.LongSupplier dimensionSeed;
    private final Map<BlockPos,List<StockTrialDispensing.Weighted>> dispensing=new HashMap<>();
    private final Set<BlockPos> displays=new HashSet<>();
    private java.util.function.Function<UUID,LiveResidentMobs.TrialResident> tracked;
    void tracked(java.util.function.Function<UUID,LiveResidentMobs.TrialResident> lookup){
        if(tracked!=null)throw new IllegalStateException("trial tracked residents already bound");
        tracked=Objects.requireNonNull(lookup);
    }
    private BooleanSupplier displayReady;
    private java.util.function.Supplier<java.util.OptionalLong> reserveDisplay;
    void display(BooleanSupplier ready,java.util.function.Supplier<java.util.OptionalLong> reserve){
        if(displayReady!=null)throw new IllegalStateException("trial display already bound");
        displayReady=Objects.requireNonNull(ready);reserveDisplay=Objects.requireNonNull(reserve);
    }
    boolean hasDisplay(BlockPos pos){return displays.contains(pos);}

    void dispensing(StockBlockLoot loot,java.util.function.LongSupplier seed){
        if(dispensingLoot!=null||rewardLoot!=null)throw new IllegalStateException("trial loot already bound");
        if(loot.stockTrialDispensingReady()){dispensingLoot=loot;dimensionSeed=Objects.requireNonNull(seed);}
        if(loot.stockTrialRewardReady())rewardLoot=loot;
    }
    /** The transient native block-entity-lifetime cache, not persisted data
     * or a client/guest item inventory. */
    List<StockTrialDispensing.Weighted> cachedDispensing(BlockPos pos){return dispensing.getOrDefault(pos,List.of());}
    void unload(BlockPos.ChunkPos column){
        dispensing.keySet().removeIf(pos->pos.chunk().equals(column));displays.removeIf(pos->pos.chunk().equals(column));
    }
    void changed(calcite.world.LiveChunkEditor.Edit edit,int previous){
        if(dispensing.isEmpty()&&displays.isEmpty()||edit.block()==null)return;
        if(!trialState(previous)||!trialState(edit.block().stateId())){
            var at=BlockPos.unpack(edit.block().packedPosition());dispensing.remove(at);displays.remove(at);
        }
    }
    private void drawDispensing(BlockPos pos){
        var items=dispensing.get(pos);
        if(items==null){
            items=dispensingLoot.stockTrialDispensing(StockTrialDispensing.seed(dimensionSeed.getAsLong(),pos));
            if(!items.isEmpty())dispensing.put(pos,items);
        }
        // The native item spawner chooses on every active tick, before its
        // own cooldown/candidate check. This lane never creates that item.
        StockTrialDispensing.draw(items,fluids.random());
    }

    LiveStockTrialSpawners(LivePlayWorld world,TicketedStockLevel level,LiveBlockUpdates blocks,
            LiveFluidWorld fluids,BooleanSupplier canSpawn,LiveBlockPublications output,String dimension){
        this.world=world;this.level=level;this.blocks=blocks;this.fluids=fluids;
        this.canSpawn=Objects.requireNonNull(canSpawn);this.output=Objects.requireNonNull(output);this.dimension=dimension;
    }

    static boolean isTrial(CompoundTag row){return new StringTag(KIND).equals(row.children().get("id"));}
    static boolean trialState(int state){
        var r=calcite.world.VanillaWorldRegistries.v26_4_1();
        return state>=0&&state<r.blockStates().size()&&r.commandText(state).startsWith(KIND+"[");
    }
    static boolean active(int state){
        return trialState(state)&&calcite.world.VanillaWorldRegistries.v26_4_1().commandText(state).contains(STATE+"="+ACTIVE);
    }
    private static boolean canonicalEmpty(Tag t){return t==null||t instanceof ListTag l&&(l.elementType()==0||l.elementType()==11)&&l.elements().isEmpty();}
    private static boolean validPos(BlockPos pos,CompoundTag row){
        var f=row.children();
        return isTrial(row)&&new IntTag(pos.x()).equals(f.get("x"))&&new IntTag(pos.y()).equals(f.get("y"))&&
                new IntTag(pos.z()).equals(f.get("z"));
    }
    private static long time(Map<String,Tag> f,String key){return f.get(key) instanceof LongTag n?n.value():0;}
    private static int total(Map<String,Tag> f){return f.get("total_mobs_spawned") instanceof IntTag n?n.value():0;}

    // Only known canonical Packed data, not arbitrary maps or a tracked mob
    // whose identity/current owner has not been verified.
    private static boolean valid(BlockPos pos,CompoundTag row,StockTrialSpawnerProfile profile){
        var f=row.children();
        if(!validPos(pos,row)||profile==null||!FIELDS.containsAll(f.keySet())||(!canonicalEmpty(f.get("current_mobs"))&&onlyTracked(f.get("current_mobs"))==null)||
                f.containsKey("keepPacked")&&!new ByteTag((byte)0).equals(f.get("keepPacked"))||
                f.containsKey("components")&&!new CompoundTag(Map.of()).equals(f.get("components"))||
                f.containsKey("total_mobs_spawned")&&(!(f.get("total_mobs_spawned") instanceof IntTag)||total(f)<0)||
                f.containsKey("spawn_data")&&!profile.exactSpawn(f.get("spawn_data"))||
                f.containsKey("ejecting_loot_table")&&!profile.exactReward(f.get("ejecting_loot_table")))return false;
        for(String key:List.of("cooldown_ends_at","next_mob_spawns_at"))
            if(f.containsKey(key)&&!(f.get(key) instanceof LongTag))return false;
        return players(f.get("registered_players"))>=0;
    }
    private static UUID onlyTracked(Tag value){
        if(!(value instanceof ListTag list)||list.elementType()!=11||list.elements().size()!=1)return null;
        return calcite.game.EntityUuids.read(list.elements().getFirst());
    }
    private static boolean gone(BlockPos spawner,LiveResidentMobs.TrialResident resident){
        var p=resident.position();
        double dx=Math.floor(p.x())-spawner.x(),dy=Math.floor(p.y())-spawner.y(),dz=Math.floor(p.z())-spawner.z();
        return !resident.alive()||dx*dx+dy*dy+dz*dz>2209D;
    }
    private static int players(Tag value){
        if(value==null)return 0;
        if(!(value instanceof ListTag list)||list.elementType()!=11&&!(list.elementType()==0&&list.elements().isEmpty())||list.elements().size()>12)return -1;
        var uuids=new HashSet<UUID>();var input=new ArrayList<UUID>();
        for(var raw:list.elements()){
            if(!(raw instanceof IntArrayTag a)||a.length()!=4)return -1;
            var u=new UUID(((long)a.get(0)<<32)|(a.get(1)&0xffffffffL),((long)a.get(2)<<32)|(a.get(3)&0xffffffffL));
            if(!uuids.add(u))return -1;input.add(u);
        }
        // A whole fresh native set under its first growth threshold, already
        // in its serialized bucket order. Other live bucket histories fenced.
        return new ArrayList<>(uuids).equals(input)?input.size():-1;
    }
    record SpawnDraw(calcite.world.WorldgenRandom.Legacy.State before,
                     calcite.world.WorldgenRandom.Legacy.State after,int bound,int selection,CompoundTag data){}
    record RewardDraw(calcite.world.WorldgenRandom.Legacy.State before,
                      calcite.world.WorldgenRandom.Legacy.State after,int bound,int selection,String table,
                      SavedRandomSequences.StockTrialPreview<Stack> loot,LiveItemEntities.TrialRewardDrop drop){}
    record Turn(int state,CompoundTag row,String sound,int intermediate,boolean dispense,
                SpawnDraw spawn,boolean makeDisplay,RewardDraw reward){
        boolean markUpdated(){return spawn!=null;}
    }
    private RewardDraw planReward(BlockPos pos,StockTrialSpawnerProfile profile,boolean omen,Tag cached){
        // Only an already registered, completed ordinary saved trial with
        // a known absent live roster and exact held item owner. No player
        // discovery or live spawn/collision authority is inferred here.
        if(rewardLoot==null||rewardItems==null||level.hasRegisteredPlayers()
                ||!(fluids.random() instanceof StockLevelRandom source))return null;
        var before=source.snapshot();var detached=calcite.world.WorldgenRandom.Legacy.fromState(before);
        int bound=0,selection=-1;String table;
        if(cached instanceof StringTag known)table=known.value();
        else{
            bound=profile.rewardWeight(omen);if(bound<=0)return null;
            selection=detached.nextInt(bound);table=profile.rewardAt(omen,selection);
        }
        if(table==null||!StockTrialRewards.TABLES.contains(table))return null;
        var loot=rewardLoot.previewStockTrialReward(table);
        var toss=StockTrialRewards.throwUp(pos,detached);
        var drop=rewardItems.previewStockTrialReward(loot.result(),toss).orElse(null);
        return drop==null?null:new RewardDraw(before,detached.snapshot(),bound,selection,table,loot,drop);
    }
    private boolean rewardCurrent(RewardDraw draw){
        return !level.hasRegisteredPlayers()&&fluids.random() instanceof StockLevelRandom random
                &&random.snapshot().equals(draw.before())&&draw.loot().current()&&rewardItems.currentStockTrialReward(draw.drop());
    }
    private void commitReward(BlockPos pos,RewardDraw draw){
        if(!rewardCurrent(draw))throw new IllegalStateException("stock trial reward lost its committed source");
        var random=(StockLevelRandom)fluids.random();
        if(draw.bound()>0&&random.nextInt(draw.bound())!=draw.selection())
            throw new IllegalStateException("trial loot table draw changed");
        draw.loot().commit();
        var toss=StockTrialRewards.throwUp(pos,random);
        if(!toss.equals(draw.drop().toss())||!random.snapshot().equals(draw.after()))
            throw new IllegalStateException("trial reward level motion changed");
        rewardItems.commitStockTrialReward(draw.drop());
        output.levelEvent(dimension,pos,3014,0);
    }
    private SpawnDraw planSpawn(StockTrialSpawnerProfile profile,boolean omen){
        if(!(fluids.random() instanceof StockLevelRandom source))return null;
        int weight=profile.spawnWeight(omen);if(weight<=0)return null;
        var start=source.snapshot();var detached=calcite.world.WorldgenRandom.Legacy.fromState(start);
        int selected=detached.nextInt(weight);var data=profile.spawnAt(omen,selected);
        return data==null?null:new SpawnDraw(start,detached.snapshot(),weight,selected,data);
    }
    private void commitSpawn(BlockPos pos,Turn turn){
        if(turn.spawn()!=null){
            var draw=turn.spawn();var random=(StockLevelRandom)fluids.random();
            if(!random.snapshot().equals(draw.before())||random.nextInt(draw.bound())!=draw.selection()||
                    !random.snapshot().equals(draw.after()))throw new IllegalStateException("stock trial level draw lost its held receipt");
        }
        if(turn.makeDisplay()){
            if(reserveDisplay.get().isEmpty())throw new IllegalStateException("stock trial display lost its constructor receipt");
            displays.add(pos);
        }
    }
    private static void resetStatistics(Map<String,Tag> data){
        data.remove("registered_players");data.remove("total_mobs_spawned");
        data.remove("next_mob_spawns_at");data.remove("cooldown_ends_at");
    }
    private static CompoundTag lead(CompoundTag old,Map<String,Tag> data){
        // Native lead_block_entity_values rebuilds the fresh JavaHashMap each
        // turn with Packed's keys first, then the old remaining keys.
        var fresh=new HashMap<String,Tag>();
        for(String key:DATA)if(data.containsKey(key))fresh.put(key,data.get(key));
        for(var e:old.children().entrySet())if(!dataKey(e.getKey()))fresh.put(e.getKey(),e.getValue());
        return new CompoundTag(fresh);
    }
    private static boolean dataKey(String key){for(String field:DATA)if(field.equals(key))return true;return false;}
    static boolean exactRow(CompoundTag a,CompoundTag b){
        return a.equals(b)&&new ArrayList<>(a.children().keySet()).equals(new ArrayList<>(b.children().keySet()));
    }

    static boolean readyToOpen(long now,long end){return (float)now>=(float)(end-LENGTH)+40F;}
    static boolean readyToEject(long now,long end){return (float)(now-(end-LENGTH))%30F==0F;}

    private Turn turn(BlockPos pos,int state,CompoundTag row,long now){
        var profile=StockTrialSpawnerProfile.named(row);
        if(!trialState(state)||!valid(pos,row,profile))return null;
        var before=blocks.prop(state,STATE);boolean omen="true".equals(blocks.prop(state,"ominous"));
        int next=state,intermediate=-1;String sound=null;boolean dispense=false,makeDisplay=false;SpawnDraw spawn=null;RewardDraw reward=null;
        var data=new LinkedHashMap<>(row.children());
        if(canonicalEmpty(data.get("current_mobs")))data.remove("current_mobs");
        else{
            // TrialSpawner.tickServer first checks its current entity UUIDs,
            // before any of the state-specific rule, player or timer work.
            // We can establish dead/distant for the *actual held resident*.
            // Missing/unlisted/unknown entities are not invented as gone.
            if(tracked==null||!profile.tracksZombie(omen))return null;
            var resident=tracked.apply(onlyTracked(data.get("current_mobs")));if(resident==null)return null;
            if(gone(pos,resident)){
                data.remove("current_mobs");
                long soon=now+(long)profile.ticksBetweenSpawn(omen);
                if(soon==0)data.remove("next_mob_spawns_at");else data.put("next_mob_spawns_at",new LongTag(soon));
            }
        }
        int current=data.containsKey("current_mobs")?1:0;
        if(canonicalEmpty(data.get("registered_players")))data.remove("registered_players");
        long end=time(data,"cooldown_ends_at");
        for(String key:List.of("cooldown_ends_at","next_mob_spawns_at"))
            if(time(data,key)==0)data.remove(key);
        if(total(data)==0)data.remove("total_mobs_spawned");
        int registered=players(data.get("registered_players"));
        boolean enabled=canSpawn.getAsBoolean();
        // The native player detector acts on the packed position modulo 20.
        // On its turn, only an entirely absent level roster proves no omen or
        // detection can occur. An existing roster is not treated as invisible.
        boolean detectorQuiet=(pos.pack()+now)%20!=0||!level.hasRegisteredPlayers();
        switch(before){
            case INACTIVE -> {
                // Native display initialization is independent of canSpawnInLevel.
                // It does not add an entity to the level, but its actual
                // constructor consumes one ID and seed for the authored type.
                if(!displays.contains(pos)){
                    if(displayReady==null||!displayReady.getAsBoolean())return null;
                    if(!data.containsKey("spawn_data")){
                        spawn=planSpawn(profile,omen);if(spawn==null)return null;
                        data.put("spawn_data",spawn.data());
                    }
                    if(!profile.exactSpawn(data.get("spawn_data")))return null;
                    makeDisplay=true;
                }
                next=blocks.with(state,STATE,WAIT);
            }
            case WAIT,ACTIVE -> {
                if(!enabled){
                    resetStatistics(data);
                    if(ACTIVE.equals(before))next=blocks.with(state,STATE,WAIT);
                }else{
                    if(!profile.hasSpawn(omen)||!detectorQuiet||ACTIVE.equals(before)&&registered==0)return null;
                    if(WAIT.equals(before)){
                        if(!data.containsKey("spawn_data")){
                            spawn=planSpawn(profile,omen);if(spawn==null)return null;
                            data.put("spawn_data",spawn.data());
                        }
                        if(registered>0)next=blocks.with(state,STATE,ACTIVE);
                    }else{
                        if(!data.containsKey("spawn_data"))return null;
                        int target=profile.targetTotal(omen,Math.max(0,registered-1));
                        // The normal mob spawn owner is still unavailable.
                        // Never spend any trial RNG on the unsupported turn.
                        if(total(data)<target&&current<profile.targetSimultaneous(omen,Math.max(0,registered-1))&&
                                now>=time(data,"next_mob_spawns_at"))return null;
                        if(omen){
                            // Native item placement checks its cooldown after
                            // the weighted draw. Once due, absence of the
                            // whole level roster proves it has no candidate.
                            if(dispensingLoot==null||!profile.authenticOminousDispensing()||
                                    (now>=end&&level.hasRegisteredPlayers()))return null;
                            dispense=true;
                        }
                        if(total(data)>=target&&current==0){
                            long until=now+LENGTH;
                            if(until==0)data.remove("cooldown_ends_at");
                            else data.put("cooldown_ends_at",new LongTag(until));
                            data.remove("total_mobs_spawned");data.remove("next_mob_spawns_at");
                            next=blocks.with(state,STATE,WAIT_REWARD);
                        }
                    }
                }
            }
            case WAIT_REWARD -> {
                if(readyToOpen(now,end)){
                    next=blocks.with(state,STATE,EJECT);sound="minecraft:block.trial_spawner.open_shutter";
                }
            }
            case EJECT -> {
                if(readyToEject(now,end)){
                    if(registered!=0){
                        if(current!=0)return null;
                        reward=planReward(pos,profile,omen,data.get("ejecting_loot_table"));
                        if(reward==null)return null;
                        data.put("ejecting_loot_table",new StringTag(reward.table()));
                        var remaining=((ListTag)data.get("registered_players")).elements().subList(1,registered);
                        if(remaining.isEmpty())data.remove("registered_players");
                        else data.put("registered_players",new ListTag(11,remaining));
                    }else{
                        data.remove("ejecting_loot_table");next=blocks.with(state,STATE,COOL);
                        sound="minecraft:block.trial_spawner.close_shutter";
                    }
                }
            }
            case COOL -> {
                if(!omen&&!detectorQuiet)return null;
                if(registered!=0){
                    data.remove("total_mobs_spawned");data.remove("next_mob_spawns_at");
                    next=blocks.with(state,STATE,ACTIVE);
                }else if(now>=end){
                    if(omen){
                        // Native removeOminous first issues its own flags-3
                        // state write, before TrialData.reset and setState.
                        intermediate=blocks.with(next,"ominous","false");next=intermediate;
                    }
                    next=blocks.with(next,STATE,WAIT);resetStatistics(data);data.remove("spawn_data");data.remove("current_mobs");
                }
            }
            default -> {return null;}
        }
        return new Turn(next,lead(row,data),sound,intermediate,dispense,spawn,makeDisplay,reward);
    }

    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        if(!isTrial(row))return false;
        var f=row.children();
        if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var pos=new BlockPos(x.value(),y.value(),z.value());
        if(!pos.chunk().equals(column))return true;
        int state=world.state(pos).orElse(-1);
        var turn=turn(pos,state,row,world.gameTime());
        if(turn==null||turn.reward()!=null&&!rewardCurrent(turn.reward()))return true;
        boolean same=state==turn.state()&&exactRow(row,turn.row());
        // No owner traversal for an unchanged quiet row. The plan has only
        // used a detached RNG, all committed draws/edits still require the
        // exact unique physically held source.
        if(same&&!turn.dispense()&&!turn.markUpdated()&&!turn.makeDisplay()&&turn.reward()==null)return true;
        if(!world.uniqueBlockEntity(pos,row))return true;
        if(same){
            if(turn.dispense())drawDispensing(pos);
            return true;
        }
        if(state==turn.state()){
            // Pure Packed normalization has no native outward notification.
            // Draw only after that held physical receipt is accepted.
            boolean saved=world.commitStockTrialTurn(pos,state,row,turn,turn.reward()!=null?()->commitReward(pos,turn.reward()):
                    turn.markUpdated()?()->{commitSpawn(pos,turn);blocks.analogChanged(pos);}:null,
                    turn.markUpdated()?()->output.stockTrialSpawner(dimension,pos,turn.state(),turn.row()):null);
            if(saved&&turn.dispense())drawDispensing(pos);
            return true;
        }
        // Native state changes call setChanged then setBlockAndUpdate. Run
        // the existing physical CAS replacement; no sound/packet before save.
        if(turn.intermediate()!=-1){
            var plain=new Turn(turn.intermediate(),row,null,-1,false,null,false,null);
            if(!world.commitStockTrialTurn(pos,state,row,plain,null,
                    ()->output.stockTrialSpawner(dimension,pos,plain.state(),row)))return true;
            state=plain.state();
        }
        int prior=state;
        if(!world.commitStockTrialTurn(pos,state,row,turn,()->{
            commitSpawn(pos,turn);
            if(turn.markUpdated()){
                blocks.analogChanged(pos);
                output.stockTrialSpawner(dimension,pos,prior,turn.row());
            }
            // Native item selection precedes its state change callbacks.
            // Put its draw on this exact physical commit receipt so a
            // refused/retried save cannot spend the level sequence twice.
            if(turn.dispense())drawDispensing(pos);
            if(turn.sound()!=null)fluids.stockSound(pos,turn.sound(),1F,1F);
            blocks.analogChanged(pos);
        },()->output.stockTrialSpawner(dimension,pos,turn.state(),turn.row())))return true;
        return true;
    }
}
