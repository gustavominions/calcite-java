package calcite.world;

import calcite.game.ScheduledBlockTicks.Saved;
import calcite.game.ScheduledBlockTicks.Tick;
import calcite.world.ManagedRuntimeLease.Due;
import calcite.wire.NbtCodec.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.*;

/** Existing physical current FULL cut with no new generation. Future queues
 * age during real resident turns, and exact admitted native scheduled block/fluid
 * callbacks may edit the held terrain. All changes are staged with the actual
 * pending queues for the compound checkpoint; unsupported work never runs. */
final class ManagedTimedTerrain {
    private final Path region;
    private final ChunkPos center;
    private final Set<ChunkPos> allowed;
    private final SavedChunkTicks codec;
    private final Map<ChunkPos,byte[]> original;
    private final Map<ChunkPos,SavedChunkTicks.Queues> queues=new LinkedHashMap<>(),pending=new LinkedHashMap<>();
    private final Map<ChunkPos,ChunkNbtDocument> edited=new LinkedHashMap<>();
    private Due activeDue;
    private calcite.game.BlockPos activeDaylight,activeStation,activeHopper,activeJukebox,activeCampfire;
    private CompoundTag currentCampfire,expectedCampfire;
    private boolean campfireWritten,campfires;
    private CompoundTag currentJukebox;
    private Map<calcite.game.BlockPos,CompoundTag> hopperRows=Map.of();
    private Map<String,Integer> hopperBefore=Map.of();
    private String suctionItem;
    private int suctionCount;
    private boolean suctionWritten;
    private CompoundTag currentStation;
    private Set<ChunkPos> activeTerrain=Set.of();
    private final Set<Due> remaining=new HashSet<>();
    private final Map<ChunkPos,Long> unpacked=new HashMap<>();
    private final Map<ChunkPos,Integer> earliest=new HashMap<>();
    private final Map<ChunkPos,StockWorldRescue.TerrainImage> staged=new LinkedHashMap<>();
    private final long age;
    private boolean published;
    ManagedTimedTerrain(Path region,ChunkPos center,Set<ChunkPos> allowed,SavedChunkTicks codec)throws IOException{
        this.region=region;this.center=center;this.allowed=allowed;this.codec=codec;
        original=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!original.keySet().equals(allowed))throw new IOException("adopted managed Overworld requires every existing FULL dependency");
        long max=0;
        for(var entry:original.entrySet()){
            var doc=ChunkNbtDocument.read(entry.getValue());
            if(doc.tag().children().get("block_entities") instanceof ListTag rows&&rows.elements().stream().anyMatch(raw->raw instanceof CompoundTag row&&new StringTag("minecraft:campfire").equals(row.children().get("id"))))campfires=true;
            var time=RescueJournalPlan.terrainTime(entry.getKey(),doc.tag().children());
            if(time<0||time>Long.MAX_VALUE-1000)throw new IOException("invalid adopted terrain age");
            max=Math.max(max,time);var pending=codec.read(entry.getKey(),doc.tag());
            int first=Integer.MAX_VALUE;
            for(var row:all(pending)){if(row.delay()<=0)throw new IOException("adopted resident terrain contains due gameplay work");first=Math.min(first,row.delay());}
            if(first!=Integer.MAX_VALUE)earliest.put(entry.getKey(),first);
            queues.put(entry.getKey(),pending);this.pending.put(entry.getKey(),pending);
        }
        age=max;
    }
    long age(){return age;}
    boolean hasCampfires(){return campfires;}
    private static List<Saved> all(SavedChunkTicks.Queues queues){
        var out=new ArrayList<Saved>(queues.blocks().size()+queues.fluids().size());out.addAll(queues.blocks());out.addAll(queues.fluids());return out;
    }
    void unpacked(ChunkPos at,long gameTime)throws IOException{
        if(!allowed.contains(at)||gameTime<age)throw new IOException("adopted queue unpack outside exact owner");
        unpacked.putIfAbsent(at,gameTime);
    }
    List<Due> beforeTurn(long time)throws IOException{
        if(published||activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty()||time<age||time>Long.MAX_VALUE-1000)throw new IOException("adopted resident age or checkpoint already retired");
        return due(time);
    }
    private List<Due> due(long time)throws IOException{
        var due=new ArrayList<Due>();
        for(var entry:earliest.entrySet()){
            long elapsed=time-unpacked.getOrDefault(entry.getKey(),time);
            if(elapsed<entry.getValue())continue;
            var rows=pending.get(entry.getKey());
            for(boolean fluid:List.of(false,true))for(var row:fluid?rows.fluids():rows.blocks())if(row.delay()<=elapsed){
                if(row.delay()!=elapsed||due.size()>=256)throw new IOException("adopted due batch exceeds exact private owner");
                due.add(new Due(fluid,row));
            }
        }
        return List.copyOf(due);
    }
    /** Native collectReady removes the entire selected phase before executing
     * its first callback. A neighboring callback can reschedule a later row
     * from that batch; it cannot be treated as a duplicate of the removed row. */
    void beginPhase(boolean fluid,long time)throws IOException{
        if(activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty())throw new IOException("managed scheduled phase still active");
        for(var current:due(time))if(current.fluid()==fluid){
            var row=current.row();var at=new ChunkPos(row.position().x()>>4,row.position().z()>>4);
            var old=pending.get(at);var next=new ArrayList<>(fluid?old.fluids():old.blocks());
            if(!next.remove(row)||!remaining.add(current))throw new IOException("missing managed collected queue row");
            pending.put(at,fluid?new SavedChunkTicks.Queues(old.blocks(),next):new SavedChunkTicks.Queues(next,old.fluids()));refreshEarliest(at);
        }
        if(remaining.isEmpty())throw new IOException("managed scheduled phase has no exact due work");
    }
    void verifyFootprint(Set<ChunkPos> terrain,Set<ChunkPos> ticking)throws IOException{
        if(published||!allowed.containsAll(terrain)||!terrain.containsAll(ticking)||!unpacked.keySet().containsAll(ticking))
            throw new IOException("managed scheduled footprint outside owned FULL/unpacked terrain");
    }
    void beginCallback(Due due,Set<ChunkPos> terrain)throws IOException{
        if(activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.contains(due)||!allowed.containsAll(terrain))throw new IOException("managed scheduled callback outside collected phase");
        activeDue=due;activeTerrain=Set.copyOf(terrain);
    }
    void scheduled(boolean fluid,Tick tick,long time)throws IOException{
        if(activeDue==null&&activeDaylight==null&&activeStation==null&&activeHopper==null&&activeJukebox==null&&activeCampfire==null||tick.trigger()<=time)throw new IOException("unexpected managed scheduled callback continuation");
        var at=new ChunkPos(tick.position().x()>>4,tick.position().z()>>4);var old=pending.get(at);
        if(old==null||!unpacked.containsKey(at))throw new IOException("managed scheduled receiver not unpacked");
        var next=new ArrayList<>(fluid?old.fluids():old.blocks());
        if(next.stream().anyMatch(row->row.position().equals(tick.position())&&row.kind()==tick.kind()))throw new IOException("managed native scheduler accepted a duplicate row");
        next.add(new Saved(tick.kind(),tick.position(),Math.toIntExact(tick.trigger()-unpacked.get(at)),tick.priority()));
        pending.put(at,fluid?new SavedChunkTicks.Queues(old.blocks(),next):new SavedChunkTicks.Queues(next,old.fluids()));refreshEarliest(at);
    }
    void completedCallback(Due due)throws IOException{
        if(!due.equals(activeDue)||!remaining.remove(due))throw new IOException("foreign managed scheduled result");
        activeDue=null;activeTerrain=Set.of();
    }
    /** Distinct native block-entity row phase, never a synthesized tick. */
    void beginDaylight(calcite.game.BlockPos pos,Set<ChunkPos> terrain)throws IOException{
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        if(published||activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty()||!allowed.containsAll(terrain)||!terrain.contains(at)||!unpacked.containsKey(at))
            throw new IOException("managed daylight outside exact block-entity row owner");
        var doc=edited.get(at);if(doc==null)doc=ChunkNbtDocument.read(original.get(at));
        if(!(doc.tag().children().get("block_entities") instanceof ListTag rows)||rows.elements().stream().noneMatch(raw->raw instanceof CompoundTag row&&
                row.children().equals(Map.of("id",new StringTag("minecraft:daylight_detector"),"x",new IntTag(pos.x()),"y",new IntTag(pos.y()),"z",new IntTag(pos.z())))))
            throw new IOException("managed daylight lacks exact current saved row identity");
        activeDaylight=pos;activeTerrain=Set.copyOf(terrain);
    }
    void completedDaylight(calcite.game.BlockPos pos)throws IOException{
        if(!pos.equals(activeDaylight))throw new IOException("foreign managed daylight row result");
        activeDaylight=null;activeTerrain=Set.of();
    }
    void beginStation(calcite.game.BlockPos pos,CompoundTag source,Set<ChunkPos> terrain)throws IOException{
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        if(published||activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty()||!allowed.containsAll(terrain)||!terrain.contains(at)||!unpacked.containsKey(at)||!ManagedHeatStation.canonicalStation(source))
            throw new IOException("managed station outside exact block-entity row owner");
        var doc=edited.get(at);if(doc==null)doc=ChunkNbtDocument.read(original.get(at));
        if(!(doc.tag().children().get("block_entities") instanceof ListTag rows)||rows.elements().stream().filter(source::equals).count()!=1||
                !source.children().get("x").equals(new IntTag(pos.x()))||!source.children().get("y").equals(new IntTag(pos.y()))||!source.children().get("z").equals(new IntTag(pos.z())))
            throw new IOException("managed station lacks exact saved row");
        activeStation=pos;currentStation=source;activeTerrain=Set.copyOf(terrain);
    }
    void completedStation(calcite.game.BlockPos pos)throws IOException{
        if(!pos.equals(activeStation))throw new IOException("foreign managed station row result");
        activeStation=null;currentStation=null;activeTerrain=Set.of();
    }
    private boolean stationOutput(Tag before,Tag after){
        if(activeStation==null||!(before instanceof ListTag old)||!(after instanceof ListTag next)||old.elementType()!=10||next.elementType()!=10||old.elements().size()!=next.elements().size())return false;
        int changed=0;CompoundTag replacement=null;
        for(int i=0;i<old.elements().size();i++){
            var a=old.elements().get(i);var b=next.elements().get(i);if(a.equals(b))continue;
            if(++changed!=1||!a.equals(currentStation)||!(b instanceof CompoundTag row)||!ManagedHeatStation.canonicalStation(row))return false;
            for(String key:List.of("id","x","y","z"))if(!row.children().get(key).equals(currentStation.children().get(key)))return false;
            replacement=row;
        }
        if(changed!=1)return false;currentStation=replacement;return true;
    }
    void beginHopper(calcite.game.BlockPos pos,Map<calcite.game.BlockPos,CompoundTag> rows,Set<ChunkPos> terrain)throws IOException{
        if(published||activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty()||!allowed.containsAll(terrain)||
                rows.isEmpty()||rows.size()>3||!rows.containsKey(pos)||!new StringTag("minecraft:hopper").equals(rows.get(pos).children().get("id")))
            throw new IOException("managed hopper outside exact ordinary store owners");
        for(var entry:rows.entrySet()){
            var p=entry.getKey();var row=entry.getValue();var at=new ChunkPos(p.x()>>4,p.z()>>4);
            if(!terrain.contains(at)||!unpacked.containsKey(at)||!ManagedHopperContainer.canonical(row)||
                    !row.children().get("x").equals(new IntTag(p.x()))||!row.children().get("y").equals(new IntTag(p.y()))||!row.children().get("z").equals(new IntTag(p.z())))
                throw new IOException("managed hopper store not owned");
            var doc=edited.get(at);if(doc==null)doc=ChunkNbtDocument.read(original.get(at));
            if(!(doc.tag().children().get("block_entities") instanceof ListTag saved)||saved.elements().stream().filter(row::equals).count()!=1)
                throw new IOException("managed hopper store before-image differs");
        }
        activeHopper=pos;activeTerrain=Set.copyOf(terrain);hopperRows=new LinkedHashMap<>(rows);hopperBefore=hopperTotals(rows);
    }
    void completedHopper(calcite.game.BlockPos pos)throws IOException{
        if(!pos.equals(activeHopper)||suctionItem!=null)throw new IOException("foreign managed hopper row result");
        if(!hopperBefore.equals(hopperTotals(hopperRows)))throw new IOException("managed hopper pair did not conserve its exact items");
        activeHopper=null;activeTerrain=Set.of();hopperRows=Map.of();hopperBefore=Map.of();
    }
    void beginSuction(calcite.game.BlockPos pos,String item,int count)throws IOException{
        if(!pos.equals(activeHopper)||suctionItem!=null||count<1)throw new IOException("managed suction outside actual hopper row");
        suctionItem=item;suctionCount=count;suctionWritten=false;
    }
    void completedSuction(calcite.game.BlockPos pos,String item,int count)throws IOException{
        if(!pos.equals(activeHopper)||!item.equals(suctionItem)||count!=suctionCount||!suctionWritten)throw new IOException("managed suction inventory not published");
        var total=new HashMap<>(hopperBefore);total.merge(item,count,Integer::sum);hopperBefore=Map.copyOf(total);
        suctionItem=null;suctionCount=0;suctionWritten=false;
    }
    private static boolean suctionAdds(Tag before,Tag after,String item,int count){
        var a=new HashMap<Byte,CompoundTag>();var b=new HashMap<Byte,CompoundTag>();
        for(var raw:((ListTag)before).elements()){var row=(CompoundTag)raw;a.put(((ByteTag)row.children().get("Slot")).value(),row);}
        for(var raw:((ListTag)after).elements()){var row=(CompoundTag)raw;b.put(((ByteTag)row.children().get("Slot")).value(),row);}
        int added=0;var slots=new HashSet<Byte>(a.keySet());slots.addAll(b.keySet());
        for(var slot:slots){
            var old=a.get(slot);var next=b.get(slot);if(Objects.equals(old,next))continue;
            if(next==null||!new StringTag(item).equals(next.children().get("id"))||old!=null&&!old.children().get("id").equals(next.children().get("id")))return false;
            int from=old==null?0:((IntTag)old.children().get("count")).value(),to=((IntTag)next.children().get("count")).value();
            if(to<=from)return false;added+=to-from;
        }
        return added==count;
    }
    private static Map<String,Integer> hopperTotals(Map<calcite.game.BlockPos,CompoundTag> rows){
        var counts=new HashMap<String,Integer>();
        for(var row:rows.values())for(var raw:((ListTag)row.children().get("Items")).elements()){
            var item=(CompoundTag)raw;counts.merge(((StringTag)item.children().get("id")).value(),((IntTag)item.children().get("count")).value(),Integer::sum);
        }
        return Map.copyOf(counts);
    }
    private static boolean oneItem(Tag before,Tag after){
        var a=new HashMap<Byte,CompoundTag>();var b=new HashMap<Byte,CompoundTag>();
        for(var raw:((ListTag)before).elements()){var row=(CompoundTag)raw;a.put(((ByteTag)row.children().get("Slot")).value(),row);}
        for(var raw:((ListTag)after).elements()){var row=(CompoundTag)raw;b.put(((ByteTag)row.children().get("Slot")).value(),row);}
        var slots=new HashSet<Byte>(a.keySet());slots.addAll(b.keySet());int changes=0;
        for(var slot:slots){
            var old=a.get(slot);var next=b.get(slot);if(Objects.equals(old,next))continue;
            if(++changes!=1||old!=null&&next!=null&&!old.children().get("id").equals(next.children().get("id")))return false;
            int from=old==null?0:((IntTag)old.children().get("count")).value(),to=next==null?0:((IntTag)next.children().get("count")).value();
            if(Math.abs(from-to)!=1)return false;
        }
        return changes==1;
    }
    private boolean hopperOutput(Tag before,Tag after){
        if(activeHopper==null||!(before instanceof ListTag old)||!(after instanceof ListTag next)||old.elementType()!=10||next.elementType()!=10||old.elements().size()!=next.elements().size())return false;
        calcite.game.BlockPos changed=null;CompoundTag replacement=null;
        for(int i=0;i<old.elements().size();i++){
            var a=old.elements().get(i);var b=next.elements().get(i);if(a.equals(b))continue;
            if(changed!=null||!(a instanceof CompoundTag source)||!(b instanceof CompoundTag row)||!ManagedHopperContainer.canonical(row))return false;
            var pos=new calcite.game.BlockPos(((IntTag)row.children().get("x")).value(),((IntTag)row.children().get("y")).value(),((IntTag)row.children().get("z")).value());
            if(!source.equals(hopperRows.get(pos))||!source.children().get("id").equals(row.children().get("id")))return false;
            var original=source.children().get("Items");var items=row.children().get("Items");
            boolean inventory=!original.equals(items),cooldown=!Objects.equals(source.children().get("TransferCooldown"),row.children().get("TransferCooldown"));
            if(inventory==cooldown)return false;
            if(inventory&&suctionItem!=null){if(suctionWritten||!pos.equals(activeHopper)||!suctionAdds(original,items,suctionItem,suctionCount))return false;suctionWritten=true;}
            else if(inventory&&!oneItem(original,items))return false;
            changed=pos;replacement=row;
        }
        if(changed==null)return false;hopperRows.put(changed,replacement);return true;
    }
    void beginJukebox(calcite.game.BlockPos pos,CompoundTag source,Set<ChunkPos> terrain)throws IOException{
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        if(published||activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty()||
                !allowed.containsAll(terrain)||!terrain.contains(at)||!unpacked.containsKey(at)||!ManagedJukeboxRow.canonical(source))
            throw new IOException("managed jukebox outside exact block-entity row owner");
        var doc=edited.get(at);if(doc==null)doc=ChunkNbtDocument.read(original.get(at));
        if(!(doc.tag().children().get("block_entities") instanceof ListTag rows)||rows.elements().stream().filter(source::equals).count()!=1||
                !source.children().get("x").equals(new IntTag(pos.x()))||!source.children().get("y").equals(new IntTag(pos.y()))||!source.children().get("z").equals(new IntTag(pos.z())))
            throw new IOException("managed jukebox lacks exact saved row");
        activeJukebox=pos;currentJukebox=source;activeTerrain=Set.copyOf(terrain);
    }
    void completedJukebox(calcite.game.BlockPos pos)throws IOException{
        if(!pos.equals(activeJukebox))throw new IOException("foreign managed jukebox row result");
        activeJukebox=null;currentJukebox=null;activeTerrain=Set.of();
    }
    private boolean jukeboxClock(Tag before,Tag after){
        if(activeJukebox==null||!(before instanceof ListTag old)||!(after instanceof ListTag next)||old.elementType()!=10||next.elementType()!=10||old.elements().size()!=next.elements().size())return false;
        int changed=0;CompoundTag replacement=null;
        for(int i=0;i<old.elements().size();i++){
            var a=old.elements().get(i);var b=next.elements().get(i);if(a.equals(b))continue;
            if(++changed!=1||!a.equals(currentJukebox)||!(b instanceof CompoundTag row)||!ManagedJukeboxRow.canonical(row)||
                    !(currentJukebox.children().get("ticks_since_song_started") instanceof LongTag elapsed))return false;
            var fields=new LinkedHashMap<>(currentJukebox.children());var clock=row.children().get("ticks_since_song_started");
            if(clock==null)fields.remove("ticks_since_song_started");
            else if(clock.equals(new LongTag(elapsed.value()+1)))fields.put("ticks_since_song_started",clock);else return false;
            if(!fields.equals(row.children()))return false;replacement=row;
        }
        if(changed!=1)return false;currentJukebox=replacement;return true;
    }
    void beginCampfire(calcite.game.BlockPos pos,CompoundTag source,CompoundTag expected,Set<ChunkPos> terrain)throws IOException{
        var at=new ChunkPos(pos.x()>>4,pos.z()>>4);
        if(published||activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty()||
                !allowed.containsAll(terrain)||!terrain.contains(at)||!unpacked.containsKey(at)||!ManagedCampfireRow.canonical(source)||!ManagedCampfireRow.canonical(expected))
            throw new IOException("managed campfire outside exact block-entity row owner");
        var doc=edited.get(at);if(doc==null)doc=ChunkNbtDocument.read(original.get(at));
        if(!(doc.tag().children().get("block_entities") instanceof ListTag rows)||rows.elements().stream().filter(source::equals).count()!=1||
                !source.children().get("x").equals(new IntTag(pos.x()))||!source.children().get("y").equals(new IntTag(pos.y()))||!source.children().get("z").equals(new IntTag(pos.z())))
            throw new IOException("managed campfire lacks exact saved row");
        for(String field:List.of("id","x","y","z","CookingTotalTimes"))if(!source.children().get(field).equals(expected.children().get(field)))throw new IOException("managed campfire plan changed immutable row facts");
        activeCampfire=pos;currentCampfire=source;expectedCampfire=expected;campfireWritten=false;activeTerrain=Set.copyOf(terrain);
    }
    void completedCampfire(calcite.game.BlockPos pos)throws IOException{
        if(!pos.equals(activeCampfire)||campfireWritten==currentCampfire.equals(expectedCampfire))throw new IOException("managed campfire row did not publish exact planned result");
        activeCampfire=null;currentCampfire=null;expectedCampfire=null;campfireWritten=false;activeTerrain=Set.of();
    }
    private boolean campfireResult(Tag before,Tag after){
        if(activeCampfire==null||campfireWritten||!(before instanceof ListTag old)||!(after instanceof ListTag next)||old.elementType()!=10||next.elementType()!=10||old.elements().size()!=next.elements().size())return false;
        int changed=0;for(int i=0;i<old.elements().size();i++){
            var a=old.elements().get(i);var b=next.elements().get(i);if(a.equals(b))continue;
            if(++changed!=1||!a.equals(currentCampfire)||!b.equals(expectedCampfire))return false;
        }
        if(changed!=1)return false;campfireWritten=true;return true;
    }
    private void refreshEarliest(ChunkPos at){
        int first=Integer.MAX_VALUE;for(var row:all(pending.get(at)))first=Math.min(first,row.delay());
        if(first==Integer.MAX_VALUE)earliest.remove(at);else earliest.put(at,first);
    }
    void edit(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after)throws IOException{
        if(activeDue==null&&activeDaylight==null&&activeStation==null&&activeHopper==null&&activeJukebox==null&&activeCampfire==null||published||!activeTerrain.contains(at))
            throw new IOException("managed mutable terrain outside actual admitted callback");
        var current=edited.get(at);byte[] expected=current==null?original.get(at):current.bytes();
        if(!Arrays.equals(before.bytes(),expected)||!before.position().equals(after.position()))throw new IOException("managed scheduled terrain before-image differs");
        var prior=new LinkedHashMap<>(before.tag().children());var next=new LinkedHashMap<>(after.tag().children());
        if((activeHopper!=null||activeCampfire!=null)&&(!Objects.equals(prior.get("sections"),next.get("sections"))||!Objects.equals(prior.get("Heightmaps"),next.get("Heightmaps"))||
                Objects.equals(prior.get("block_entities"),next.get("block_entities"))))throw new IOException("managed hopper cannot change terrain outside actual inventory/cooldown row");
        for(String key:List.of("sections","Heightmaps","LastUpdate")){prior.remove(key);next.remove(key);}
        if(!Objects.equals(prior.get("block_entities"),next.get("block_entities"))){
            if(!comparatorOutput(prior.get("block_entities"),next.get("block_entities"))&&!stationOutput(prior.get("block_entities"),next.get("block_entities"))&&!hopperOutput(prior.get("block_entities"),next.get("block_entities"))&&!jukeboxClock(prior.get("block_entities"),next.get("block_entities"))&&!campfireResult(prior.get("block_entities"),next.get("block_entities")))throw new IOException("private scheduled sidecar change outside active comparator output");
            prior.remove("block_entities");next.remove("block_entities");
        }
        if(!prior.equals(next))throw new IOException("managed scheduled callback changed unrelated saved terrain facts");
        edited.put(at,after);
    }
    /** Actual light-engine arrivals may reconcile a freshly reopened lit
     * FULL footprint before any resident callback. This separate internal
     * receipt cannot change palettes, sidecars, heightmaps or pending work. */
    void reconcileLighting(ChunkPos at,ChunkNbtDocument before,ChunkNbtDocument after)throws IOException{
        if(published||!allowed.contains(at)||(activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null)&&!activeTerrain.contains(at))throw new IOException("managed lighting outside exact held terrain");
        var current=edited.get(at);byte[] expected=current==null?original.get(at):current.bytes();
        if(!Arrays.equals(before.bytes(),expected)||!before.position().equals(after.position())||!before.rootName().equals(after.rootName()))
            throw new IOException("managed lighting before-image differs");
        var prior=new LinkedHashMap<>(before.tag().children());var next=new LinkedHashMap<>(after.tag().children());
        for(String field:List.of("sections","LastUpdate")){prior.remove(field);next.remove(field);}
        if(!prior.equals(next)||!terrainSections(before).equals(terrainSections(after)))throw new IOException("managed light arrival changed non-light terrain");
        edited.put(at,after);
    }
    private static List<CompoundTag> terrainSections(ChunkNbtDocument doc)throws IOException{
        var result=new ArrayList<CompoundTag>();var seen=new HashSet<Integer>();
        for(var section:doc.sections()){
            if(!seen.add(section.y()))throw new IOException("duplicate managed light section");
            var fields=new LinkedHashMap<>(section.tag().children());
            for(String key:List.of("SkyLight","BlockLight")){
                var light=fields.remove(key);if(light!=null&&(!(light instanceof ByteArrayTag bytes)||bytes.value().length!=2048))throw new IOException("invalid managed light section");
            }
            // Light-only boundary sections can appear/retire in the real
            // engine. Every section carrying terrain facts stays exact.
            if(fields.size()!=1)result.add(new CompoundTag(fields));
        }
        return List.copyOf(result);
    }
    private boolean comparatorOutput(Tag before,Tag after){
        if(activeDue==null||activeDue.fluid()||activeDue.row().kind()!=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:comparator"))||
                !(before instanceof ListTag old)||!(after instanceof ListTag next)||old.elementType()!=10||next.elementType()!=10||old.elements().size()!=next.elements().size())return false;
        var pos=activeDue.row().position();int changed=0;
        for(int i=0;i<old.elements().size();i++){
            var a=old.elements().get(i);var b=next.elements().get(i);if(a.equals(b))continue;
            if(++changed!=1||!(a instanceof CompoundTag x)||!(b instanceof CompoundTag y)||
                    !new StringTag("minecraft:comparator").equals(x.children().get("id"))||!new IntTag(pos.x()).equals(x.children().get("x"))||
                    !new IntTag(pos.y()).equals(x.children().get("y"))||!new IntTag(pos.z()).equals(x.children().get("z"))||
                    !(y.children().get("OutputSignal") instanceof IntTag signal)||signal.value()<0||signal.value()>15)return false;
            var f=new LinkedHashMap<>(x.children());f.put("OutputSignal",signal);if(!f.equals(y.children()))return false;
        }
        return changed==1;
    }
    private SavedChunkTicks.Queues reduced(ChunkPos at,long time)throws IOException{
        var old=pending.get(at);if(old==null)throw new IOException("foreign adopted scheduled queue");
        long elapsed=unpacked.containsKey(at)?time-unpacked.get(at):0;
        if(elapsed<0||elapsed>120)throw new IOException("adopted queue delay outside one real drain");
        return new SavedChunkTicks.Queues(reduce(old.blocks(),elapsed),reduce(old.fluids(),elapsed));
    }
    private static List<Saved> reduce(List<Saved> rows,long elapsed)throws IOException{
        if(elapsed==0)return rows;
        var out=new ArrayList<Saved>(rows.size());
        for(var row:rows){long remaining=row.delay()-elapsed;if(remaining<=0)throw new IOException("adopted due queue cannot be staged");
            out.add(new Saved(row.kind(),row.position(),(int)remaining,row.priority()));}
        return List.copyOf(out);
    }
    void stage(ChunkPos at,SavedChunkTicks.Queues actual,long time)throws IOException{
        if(published)throw new IOException("adopted scheduled terrain already published");
        var expected=reduced(at,time);
        if(!actual.equals(expected))throw new IOException("actual adopted queue projection differs from elapsed native delays");
        if(actual.equals(queues.get(at))&&!edited.containsKey(at))return;
        var doc=edited.containsKey(at)?edited.get(at):ChunkNbtDocument.read(original.get(at));var fields=new LinkedHashMap<>(doc.tag().children());
        fields.putAll(codec.pack(time,actual).children());var next=doc.withTag(new CompoundTag(fields));
        var image=new StockWorldRescue.TerrainImage(at,next.tag(),AnvilCompression.DEFLATE.compress(next.bytes()));
        if(image.deflate().length>900000)throw new IOException("adopted queue checkpoint exceeds inline owner");
        var previous=staged.putIfAbsent(at,image);
        if(previous!=null&&!Arrays.equals(previous.deflate(),image.deflate()))throw new IOException("adopted queue checkpoint changed after staging");
    }
    Map<ChunkPos,StockWorldRescue.TerrainImage> images(long time)throws IOException{
        if(published)return Map.of();
        if(activeDue!=null||activeDaylight!=null||activeStation!=null||activeHopper!=null||activeJukebox!=null||activeCampfire!=null||!remaining.isEmpty())throw new IOException("managed scheduled phase not completely drained");
        for(var at:allowed)if(!staged.containsKey(at)){
            var exact=reduced(at,time);if(!exact.equals(queues.get(at)))throw new IOException("missing actual adopted scheduled queue checkpoint");
            if(edited.containsKey(at))stage(at,exact,time);
        }
        return Collections.unmodifiableMap(staged);
    }
    Map<ChunkPos,byte[]> compressed(long time)throws IOException{
        var out=new LinkedHashMap<ChunkPos,byte[]>();images(time).forEach((at,image)->out.put(at,image.deflate()));return out;
    }
    void publish(long time)throws IOException{
        var images=images(time);if(images.isEmpty())return;
        var before=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!before.keySet().equals(original.keySet()))throw new IOException("adopted terrain before-image slots changed");
        for(var row:before.entrySet())if(!Arrays.equals(row.getValue(),original.get(row.getKey())))throw new IOException("adopted terrain before-image changed");
        try(var file=AnvilRegionFile.open(region,center.regionX(),center.regionZ(),false)){
            if(!file.diagnostics().isEmpty())throw new IOException("adopted region is no longer exact");
            for(var image:images.values())file.writePreflightCompressed(image.position(),image.deflate(),AnvilCompression.DEFLATE,(int)java.time.Instant.now().getEpochSecond());
            file.force();
        }
        RescueFilesystem.syncDirectory(region);
        var after=ManagedRuntimeLease.physicalRows(region,center,allowed);
        if(!after.keySet().equals(original.keySet()))throw new IOException("adopted terrain checkpoint slots differ");
        for(var row:after.entrySet()){
            var expected=images.get(row.getKey());byte[] raw=expected==null?original.get(row.getKey()):AnvilCompression.DEFLATE.decompress(expected.deflate());
            if(!Arrays.equals(raw,row.getValue()))throw new IOException("adopted terrain checkpoint differs");
        }
        published=true;
    }
}
