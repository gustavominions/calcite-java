package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.ChunkNbtDocument;
import calcite.world.RuntimePalette;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.*;

/** Held canonical stock sensors, plus isolated real source-less stock events. */
final class LiveSavedVibrations {
    private static final StringTag SENSOR=new StringTag("minecraft:sculk_sensor");
    private static final StringTag CALIBRATED=new StringTag("minecraft:calibrated_sculk_sensor");
    private static final StringTag SHRIEKER=new StringTag("minecraft:sculk_shrieker");
    private static final String TENDRILS="minecraft:sculk_sensor_tendrils_clicking";
    private LiveItemEntities arrowItems;
    private Set<UUID> arrowOnline=Set.of();
    private boolean completeOrdinaryRoster;
    void arrowSources(LiveItemEntities items,Set<UUID> online){
        arrowItems=items;arrowOnline=Set.copyOf(online);completeOrdinaryRoster=false;
    }
    /** The ordinary production cohort supplies its complete admitted player
     * cut before the dimension turn. Direct fixtures need not do so. */
    void productionArrowSources(LiveItemEntities items,Set<UUID> online){
        arrowSources(items,online);completeOrdinaryRoster=items!=null;
    }
    static final int NOTE_POST_RADIUS=16,NOTE_LISTENER_RADIUS=8,CALIBRATED_LISTENER_RADIUS=16;
    private static final Set<String> WOOL=Set.of("minecraft:white_wool","minecraft:orange_wool","minecraft:magenta_wool",
            "minecraft:light_blue_wool","minecraft:yellow_wool","minecraft:lime_wool","minecraft:pink_wool","minecraft:gray_wool",
            "minecraft:light_gray_wool","minecraft:cyan_wool","minecraft:purple_wool","minecraft:blue_wool","minecraft:brown_wool",
            "minecraft:green_wool","minecraft:red_wool","minecraft:black_wool");
    private static final Set<Tag> OTHER=Set.of(SENSOR,CALIBRATED,
            new StringTag("minecraft:sculk_shrieker"),new StringTag("minecraft:sculk_catalyst"));
    private static final Set<String> EVENT_KEYS=Set.of("game_event","distance","pos","source","projectile_owner");
    private static final Set<String> CARRIED_KEYS=Set.of("event","selector","event_delay");
    private static final Set<String> SELECTOR_KEYS=Set.of("event","tick");
    private static final VanillaWorldRegistries R=VanillaWorldRegistries.v26_4_1();

    @FunctionalInterface interface Particle {
        boolean send(Vec3 from,BlockPos sensor,int ticks);
    }
    private Particle particle;
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final Set<BlockPos> reloaded=new HashSet<>();

    LiveSavedVibrations(TicketedStockLevel level,LivePlayWorld world,LiveBlockUpdates blocks){
        this.level=level;this.world=world;this.blocks=blocks;
    }
    void feedback(Particle particle){this.particle=Objects.requireNonNull(particle);}
    void unload(BlockPos.ChunkPos chunk){reloaded.removeIf(pos->pos.chunk().equals(chunk));}

    private record Event(CompoundTag raw,Vec3 from,float distance,int frequency){}
    private record Carried(Event current,int travel,Event candidate,long chosenAt){}
    private static boolean uuid(Tag raw){return raw==null||raw instanceof IntArrayTag t&&t.value().length==4;}
    private static Event event(CompoundTag row,int radius,boolean shrieker){
        var m=row.children();
        if(!EVENT_KEYS.containsAll(m.keySet())||!(m.get("game_event") instanceof StringTag id)||!id.value().startsWith("minecraft:")
                ||!(m.get("distance") instanceof FloatTag distance)||!Float.isFinite(distance.value())
                ||distance.value()<1||distance.value()>radius||!(m.get("pos") instanceof ListTag list)||list.elementType()!=6
                ||list.elements().size()!=3||!uuid(m.get("source"))||!uuid(m.get("projectile_owner")))return null;
        int freq=LiveGameEvents.frequency(id.value());
        if(shrieker){if(!TENDRILS.equals(id.value())||freq!=0||m.get("source")==null)return null;}
        else if(freq<=0||freq>15||id.value().startsWith("minecraft:resonate_")&&!id.value().equals("minecraft:resonate_"+freq))return null;
        var from=new Vec3(((DoubleTag)list.elements().get(0)).value(),((DoubleTag)list.elements().get(1)).value(),((DoubleTag)list.elements().get(2)).value());
        if(!Double.isFinite(from.x())||!Double.isFinite(from.y())||!Double.isFinite(from.z()))return null;
        return new Event(row,from,distance.value(),freq);
    }
    private static Carried carried(Tag tag,int radius){return carried(tag,radius,false);}
    private static Carried carried(Tag tag,int radius,boolean shrieker){
        if(!(tag instanceof CompoundTag c))return null;
        var fields=c.children();
        if(!CARRIED_KEYS.containsAll(fields.keySet())||!(fields.get("selector") instanceof CompoundTag selector)
                ||!(fields.get("event_delay") instanceof IntTag delay)||delay.value()<0)return null;
        var s=selector.children();
        if(!SELECTOR_KEYS.containsAll(s.keySet())||!(s.get("tick") instanceof LongTag tick))return null;
        Event current=fields.get("event") instanceof CompoundTag raw?event(raw,radius,shrieker):null;
        Event candidate=s.get("event") instanceof CompoundTag raw?event(raw,radius,shrieker):null;
        if(fields.containsKey("event")&&current==null||s.containsKey("event")&&candidate==null
                ||current==null&&delay.value()!=0||current!=null&&delay.value()>(int)current.distance
                ||candidate==null&&tick.value()!=-1)return null;
        return new Carried(current,delay.value(),candidate,tick.value());
    }
    private static CompoundTag tag(Event current,int travel,Event candidate,long chosenAt){
        var s=new LinkedHashMap<String,Tag>();
        if(candidate!=null)s.put("event",candidate.raw);
        s.put("tick",new LongTag(candidate==null?-1:chosenAt));
        var map=new LinkedHashMap<String,Tag>();
        if(current!=null)map.put("event",current.raw);
        map.put("selector",new CompoundTag(s));map.put("event_delay",new IntTag(travel));
        return new CompoundTag(map);
    }
    static int countDown(int travel){return Math.max(0,travel-1);}
    static boolean chosenBy(long selected,long now){return selected<now;}
    private static int floor(double n){return (int)Math.floor(n);}
    static int receivedPower(Vec3 from,BlockPos sensor){return receivedPower(from,sensor,false);}
    static int receivedPower(Vec3 from,BlockPos sensor,boolean calibrated){
        double dx=(double)floor(from.x())-sensor.x(),dy=(double)floor(from.y())-sensor.y(),dz=(double)floor(from.z())-sensor.z();
        float distance=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
        return Math.max(1,15-(int)Math.floor((15.0/(calibrated?16:8))*distance));
    }
    private boolean aroundTicking(BlockPos p){
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var check=new ChunkPos((p.x()>>4)+dx,(p.z()>>4)+dz);
            if(!level.blocksTicking(check)||level.full(check).isEmpty())return false;
        }
        return true;
    }
    private boolean isolated(BlockPos p){
        // No resonance or downstream stock listener is represented by this
        // arrival slice. All nine surrounding block-ticking columns are held.
        for(var side:Direction.values()){
            var state=world.state(side.move(p));
            if(state.isEmpty()||R.commandText(state.getAsInt()).equals("minecraft:amethyst_block"))return false;
        }
        for(int dx=-1;dx<=1;dx++)for(int dz=-1;dz<=1;dz++){
            var full=level.full(new ChunkPos((p.x()>>4)+dx,(p.z()>>4)+dz));
            if(full.isEmpty()||full.orElseThrow().document()==null)return false;
            if(full.orElseThrow().document().tag().children().get("block_entities") instanceof ListTag rows)
                for(Tag raw:rows.elements())if(raw instanceof CompoundTag row&&row.children().get("id")!=null&&OTHER.contains(row.children().get("id"))){
                    var fields=row.children();
                    if(!(fields.get("x") instanceof IntTag x)||!(fields.get("y") instanceof IntTag y)||!(fields.get("z") instanceof IntTag z))return false;
                    if(x.value()!=p.x()||y.value()!=p.y()||z.value()!=p.z())return false;
                }
        }
        return true;
    }
    private static boolean plausible(Event event,BlockPos sensor){
        if(event==null)return true;
        double dx=event.from.x()-(sensor.x()+.5),dy=event.from.y()-(sensor.y()+.5),dz=event.from.z()-(sensor.z()+.5);
        return (float)Math.sqrt(dx*dx+dy*dy+dz*dz)==event.distance;
    }
    private boolean soleRow(BlockPos pos,CompoundTag expected){
        var full=level.full(new ChunkPos(pos.x()>>4,pos.z()>>4));
        if(full.isEmpty()||full.orElseThrow().document()==null||
                !(full.orElseThrow().document().tag().children().get("block_entities") instanceof ListTag rows))return false;
        int count=0;
        for(Tag raw:rows.elements())if(raw instanceof CompoundTag candidate){
            var fields=candidate.children();
            if(fields.get("x") instanceof IntTag x&&fields.get("y") instanceof IntTag y&&fields.get("z") instanceof IntTag z&&
                    x.value()==pos.x()&&y.value()==pos.y()&&z.value()==pos.z()){
                if(++count!=1||!expected.equals(candidate))return false;
            }
        }
        return count==1;
    }
    private boolean stateMatches(int state,StringTag sensor){return R.commandText(state).startsWith(sensor.value()+"[");}
    private void touched(BlockPos pos){blocks.analogChanged(pos);}

    static boolean occludingStockBlock(String name){return WOOL.contains(name);}
    static boolean takesCandidate(long oldTick,long now,float oldDistance,int oldFrequency,float distance,int frequency){
        return oldTick==now&&(distance<oldDistance||(!(distance>oldDistance)&&frequency>oldFrequency));
    }
    /** -1 invalid/unsupported palette, 0 positively no wool, 1 possible tagged wool. */
    private static int occlusionPotential(ChunkNbtDocument doc,int minSection,int maxSection){
        try{
            boolean wool=false;
            for(var section:doc.sections())if(section.y()>=minSection&&section.y()<=maxSection){
                var palette=section.palette(RuntimePalette.Kind.BLOCK_STATES,R.blockStates());
                if(palette.isEmpty())continue;
                for(int state:palette.orElseThrow().pack().palette())
                    if(occludingStockBlock(R.blockName(R.blockType(state))))wool=true;
            }
            return wool?1:0;
        }catch(IllegalArgumentException|IllegalStateException invalid){return -1;}
    }

    /** Source-water campfire post is native before its state change, with no source/state context. */
    Candidate sourceCampfireCandidate(BlockPos from,int before,int after){
        if(particle==null||!LiveFluidWorld.validSourceCampfireDouse(before,after)||world.state(from).orElse(-1)!=before)return null;
        return prepareSourceLess(from,"minecraft:block_change");
    }
    /** Only the real stock source-water lit candle douse after its committed state and sound. */
    void sourceCandleDoused(BlockPos from,int before,int after){
        if(particle==null||!LiveFluidWorld.validSourceCandleDouse(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Native source-less old-state BLOCK_DESTROY after ordinary snow-layer removal. */
    void thermalSnowMelted(BlockPos from,int before){
        if(particle==null||!LiveThermalMelt.validSnowMelt(before,0)||world.state(from).orElse(-1)!=0)return;
        postSourceLess(from,"minecraft:block_destroy");
    }
    /** Native source-less old-state BLOCK_DESTROY of a real random stock ice melt. */
    Candidate thermalIceCandidate(BlockPos from,int before,int after){
        if(particle==null||!LiveThermalMelt.validIceMelt(before,after)||world.state(from).orElse(-1)!=before)return null;
        // Stock ordinary ice is not in the pinned dampens/occludes tags.
        return prepareSourceLess(from,"minecraft:block_destroy");
    }
    /** A verified ordinary player cadence, with only the existing checked
     * isolated sensor receiver. No new listener or actor admission. */
    void postStockElytraGlide(UUID source,Vec3 origin){
        if(particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source))return;
        var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(from,origin,"minecraft:elytra_glide",source,false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock elytra glide lost its checked receiver");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Authentic ordinary totem popped after a real lethal hit, with the
     * existing checked player source and isolated sensor receiver. */
    void postStockTotemUse(UUID source,Vec3 origin,boolean careful){
        // ITEM_INTERACT_FINISH is in #ignore_vibrations_sneaking. Keep
        // the existing isolated-sensor gate; avoided criteria are separate.
        if(careful||particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source))return;
        var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(from,origin,"minecraft:item_interact_finish",source,false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock totem use lost its checked receiver");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** The actual stock horn sound or a non-consuming timed held use ending.
     * Only the existing complete ordinary player roster and isolated receiver. */
    void postStockTimedUse(UUID source,Vec3 origin,boolean instrument,boolean careful){
        if(!instrument&&careful||particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source))return;
        var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(from,origin,instrument?"minecraft:instrument_play":"minecraft:item_interact_finish",source,false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock timed use lost its checked sensor");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Actual health loss by a checked ordinary player: the native event
     * is the victim, not what attacked them. Keep the same isolated sensor. */
    void postStockPlayerDamage(UUID player,Vec3 origin){
        if(particle==null||!completeOrdinaryRoster||player==null||!arrowOnline.contains(player))return;
        var at=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(at,origin,"minecraft:entity_damage",player,false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock direct victim lost its checked listener");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Only a committed actual held ordinary fluid receipt, with the
     * existing isolated sensor and verified player source. */
    void postStockBucketFluid(BlockPos at,boolean pickup,int state,UUID source){
        if(particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source)||world.state(at).orElse(-1)!=state)return;
        var candidate=prepareEvent(at,new Vec3(at.x()+.5,at.y()+.5,at.z()+.5),
                pickup?"minecraft:fluid_pickup":"minecraft:fluid_place",source,false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock held bucket lost its checked sensor");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    /** Actual committed stock soil transformer, with the same existing
     * ordinary verified player/source and isolated saved receiver owner. */
    void postStockSoilTool(BlockPos from,int before,int after,UUID source){
        if(particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source)||
                !StockSoilTool.valid(before,after)||world.state(from).orElse(-1)!=after)return;
        var candidate=prepareEvent(from,new Vec3(from.x()+.5,from.y()+.5,from.z()+.5),"minecraft:block_change",source,false);
        if(candidate==null)return;
        try{if(!commitArrowLand(candidate))throw new IOException("stock soil tool lost checked receiver");}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    /** The same existing verified player, final copper state, and saved
     * isolated BLOCK_CHANGE receiver. No additional source authority. */
    void postStockCopperTool(BlockPos from,int before,int after,UUID source){
        if(particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source)||
                !StockCopperTools.valid(before,after)||world.state(from).orElse(-1)!=after)return;
        var candidate=prepareEvent(from,new Vec3(from.x()+.5,from.y()+.5,from.z()+.5),"minecraft:block_change",source,false);
        if(candidate==null)return;
        try{if(!commitArrowLand(candidate))throw new IOException("stock copper tool lost checked receiver");}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    /** Actual crop's new-state BLOCK_CHANGE or source-bearing pumpkin
     * SHEAR, with the existing isolated verified saved receiver. */
    void postStockShearsBlock(BlockPos from,int before,int after,UUID source){
        boolean carved=StockShearsBlock.carveValid(before,after);
        if(particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source)||
                !carved&&!StockShearsBlock.cropValid(before,after)||world.state(from).orElse(-1)!=after)return;
        var candidate=prepareEvent(from,new Vec3(from.x()+.5,from.y()+.5,from.z()+.5),carved?"minecraft:shear":"minecraft:block_change",source,false);
        if(candidate==null)return;
        try{if(!commitArrowLand(candidate))throw new IOException("stock shears lost checked receiver");}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    /** Actual player's committed ordinary strip: new-state BLOCK_CHANGE,
     * not a command/source-less edit. Existing exact isolated sensor only. */
    void postStockAxeStrip(BlockPos from,int before,int after,UUID source){
        if(particle==null||!completeOrdinaryRoster||source==null||!arrowOnline.contains(source)||
                !StockAxeStrip.valid(before,after)||world.state(from).orElse(-1)!=after)return;
        var candidate=prepareEvent(from,new Vec3(from.x()+.5,from.y()+.5,from.z()+.5),"minecraft:block_change",source,false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock axe strip lost its checked receiver");
        }catch(IOException failure){throw new UncheckedIOException(failure);}
    }

    /** Only the existing ordinary held cauldron's source-less receipt:
     * washing/lowerFillLevel, fluid place or pickup. */
    void stockCauldronUsed(BlockPos from,int state,String event){
        if(particle==null||!StockCauldronUse.handles(state)||world.state(from).orElse(-1)!=state)return;
        if(event.equals("minecraft:block_change")||event.equals("minecraft:fluid_place")||event.equals("minecraft:fluid_pickup"))
            postSourceLess(from,event);
    }

    /** Native source-less new-state BLOCK_CHANGE of an ordinary committed soil-to-dirt turn. */
    void soilDirtChanged(BlockPos from,int before,int after){
        if(particle==null||!LiveSoilCover.validDirtConversion(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Native EventSource{} of a committed scheduled or powered stock dripleaf tilt. */
    void dripleafChanged(BlockPos from,int before,int after){
        if(particle==null||!LiveBigDripleafTilt.valid(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Projectile full-tilt source changes state. The equally distant,
     * same-tick projectile_land has frequency2, below BLOCK_CHANGE's11. */
    Candidate projectileDripleafCandidate(BlockPos from,int before){
        if(particle==null||!LiveBigDripleaf.leaf(before)||world.state(from).orElse(-1)!=before||
                "full".equals(blocks.prop(before,"tilt")))return null;
        return prepareSourceLess(from,"minecraft:block_change");
    }
    /** Native source-less BLOCK_ACTIVATE after the real empty scheduled dispenser/dropper failure. */
    void emptyDispenserFailed(BlockPos from,int state){
        if(particle==null||world.state(from).orElse(-1)!=state||!StockEmptyDispenser.empty(world,from,state))return;
        postSourceLess(from,"minecraft:block_activate");
    }
    /** Native source-less old-state BLOCK_CHANGE of an actual unpotted flower turn. */
    void eyeblossomTurned(BlockPos from,int before,int after){
        if(particle==null||!LiveEyeblossoms.validTurn(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Native source-less old-state BLOCK_CHANGE after a real saved dried ghast stage. */
    void driedGhastChanged(BlockPos from,int before,int after){
        if(particle==null||!LiveDriedGhast.valid(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Real committed stock egg placement/first crack onPlace, source-less current-state post. */
    void snifferEggPlaced(BlockPos from,int state){
        if(particle==null||!LiveSnifferEggs.supportedPlacement(state)||world.state(from).orElse(-1)!=state)return;
        postSourceLess(from,"minecraft:block_place");
    }
    /** Native source-less old-state BLOCK_CHANGE of an actual ordinary pre-hatch egg crack. */
    void turtleEggCracked(BlockPos from,int before,int after){
        if(particle==null||!LiveTurtleEggs.valid(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Native source-less new-state BLOCK_CHANGE of actual random berry growth (CAL-1293). */
    void berryGrown(BlockPos from,int before,int after){
        if(particle==null||!LiveRandomBlockTicks.validBerryGrowth(before,after)||world.state(from).orElse(-1)!=after)return;
        // This source posts after flags2. Its actual settled back input is
        // known here; other emitter admission cutoffs remain unchanged.
        postSourceLess(from,"minecraft:block_change",true);
    }
    /** Actual scheduled stock frosted-ice primary aging, not neighbor melt or player stepping. */
    Candidate frostedAgeCandidate(BlockPos from,int before,int after){
        if(particle==null||!LiveWaterBlocks.validFrostedAge(before,after)||world.state(from).orElse(-1)!=before)return null;
        // Native old frosted state is not in the pinned dampens/occludes tags.
        return prepareSourceLess(from,"minecraft:block_change");
    }
    /** Native source-less old-state BLOCK_CHANGE of one finished ordinary saved cooking stack. */
    Candidate campfireCookedCandidate(BlockPos from,int state,CompoundTag expected){
        if(particle==null||!LiveStockStations.litStockCampfire(state)||world.state(from).orElse(-1)!=state||
                LiveStockStations.ordinaryCompletedSlot(expected)<0||!world.uniqueBlockEntity(from,expected))return null;
        return prepareSourceLess(from,"minecraft:block_change");
    }
    /** Same native source-less event from a canonical held four-slot
     * campfire. The source has at least one slot actually finishing now. */
    Candidate nativeCampfireCookedCandidate(BlockPos from,int state,CompoundTag expected){
        if(particle==null||!LiveStockStations.litStockCampfire(state)||world.state(from).orElse(-1)!=state||
                !LiveStockStations.ordinaryNativeCampfireRow(expected)||!world.uniqueBlockEntity(from,expected))return null;
        int[] times=((IntArrayTag)expected.children().get("CookingTimes")).value();
        int[] totals=((IntArrayTag)expected.children().get("CookingTotalTimes")).value();
        for(var raw:((ListTag)expected.children().get("Items")).elements()){
            int slot=((ByteTag)((CompoundTag)raw).children().get("Slot")).value();
            if(times[slot]+1>=totals[slot])return prepareSourceLess(from,"minecraft:block_change");
        }
        return null;
    }
    /** Only a committed ordinary scheduled water/lava drip fill, native new-state context. */
    void drippedCauldronFilled(BlockPos from,int before,int after){
        if(particle==null||!LiveBlockUpdates.validDrippedCauldron(before,after)||world.state(from).orElse(-1)!=after)return;
        postSourceLess(from,"minecraft:block_change");
    }
    /** Only an actual, durably published stock weather empty/layered cauldron fill. */
    void cauldronFilled(BlockPos from,int before,int after){
        if(particle==null||!LivePrecipitation.validFill(before,after)||world.state(from).orElse(-1)!=after)return;
        // The pinned stock dampens_vibrations tag has no cauldron type.
        // Native empty fill posts no state, layered fill the fuller state;
        // both reach the same restricted source-less receiver path.
        postSourceLess(from,"minecraft:block_change");
    }
    /** Called exclusively by the normal powered NoteBlock neighbor edge, not by player or guest input. */
    void notePowered(BlockPos from){
        if(particle==null)return;
        var source=world.state(from);
        if(source.isEmpty()||!blocks.name(source.getAsInt()).equals("minecraft:note_block")||
                !"false".equals(blocks.prop(source.getAsInt(),"powered")))return;
        postSourceLess(from,"minecraft:note_block_play");
    }
    /** Called after the actual source-less powered gate swing's state and sound. */
    void fenceGatePowered(BlockPos from,boolean opened){
        if(particle==null)return;
        var source=world.state(from);
        String value=Boolean.toString(opened);
        if(source.isEmpty()||!blocks.fenceGate(source.getAsInt())||
                !value.equals(blocks.prop(source.getAsInt(),"powered"))||!value.equals(blocks.prop(source.getAsInt(),"open")))return;
        postSourceLess(from,opened?"minecraft:block_open":"minecraft:block_close");
    }
    static boolean sourceLessStoneButton(String name){
        return name.equals("minecraft:stone_button")||name.equals("minecraft:polished_blackstone_button");
    }
    /** Only a scheduled, arrow-insensitive stone button release after both neighbor sets and the sound. */
    void stoneButtonReleased(BlockPos from){
        if(particle==null)return;
        var source=world.state(from);
        if(source.isEmpty()||!sourceLessStoneButton(blocks.name(source.getAsInt()))||
                !"false".equals(blocks.prop(source.getAsInt(),"powered")))return;
        postSourceLess(from,"minecraft:block_deactivate");
    }
    /** Native saved plate release after both neighbor sets and its click.
     * No entering entity is substituted for the scheduled source (none). */
    void scheduledPlateReleased(BlockPos from){
        if(particle==null)return;
        var source=world.state(from);
        if(source.isEmpty()||!LivePressurePlateSupport.handles(source.getAsInt()))return;
        int state=source.getAsInt();
        if(!"false".equals(blocks.prop(state,"powered"))&&!"0".equals(blocks.prop(state,"power")))return;
        postSourceLess(from,"minecraft:block_deactivate");
    }
    /** Native hook power edge. Local click occurs before its own state write. */
    void tripwireHookPower(BlockPos from,boolean powered){
        if(particle==null)return;
        int old=world.state(from).orElse(-1);
        if(old<0||!blocks.name(old).equals("minecraft:tripwire_hook"))return;
        postSourceLess(from,powered?"minecraft:block_activate":"minecraft:block_deactivate");
    }
    record Candidate(BlockPos target,CompoundTag expected,CompoundTag listener){}
    Candidate poweredTrapdoorCandidate(BlockPos from,int expected,boolean opened){
        if(particle==null)return null;
        var source=world.state(from);
        if(source.isEmpty()||source.getAsInt()!=expected||
                LiveBlockUpdates.trapdoorMaterial(R.blockType(expected))==null||
                Boolean.toString(opened).equals(blocks.prop(expected,"powered"))||
                Boolean.toString(opened).equals(blocks.prop(expected,"open")))return null;
        return prepareSourceLess(from,opened?"minecraft:block_open":"minecraft:block_close");
    }
    /** Prepared only for the real, intact powered door pair and its triggering half. */
    Candidate poweredDoorCandidate(BlockPos from,int expected,boolean opened){
        if(particle==null)return null;
        var source=world.state(from);
        if(source.isEmpty()||source.getAsInt()!=expected||!LiveBlockUpdates.stockDoorKind(R.blockType(expected))||
                Boolean.toString(opened).equals(blocks.prop(expected,"powered"))||
                Boolean.toString(opened).equals(blocks.prop(expected,"open")))return null;
        return prepareSourceLess(from,opened?"minecraft:block_open":"minecraft:block_close");
    }
    private void postSourceLess(BlockPos from,String eventName){postSourceLess(from,eventName,false);}
    private void postSourceLess(BlockPos from,String eventName,boolean calibratedBerry){
        var candidate=prepareSourceLess(from,eventName,calibratedBerry);
        if(candidate==null)return;
        try{
            if(!world.blockEntityField(candidate.target(),"listener",candidate.listener()))
                throw new IOException("stock event candidate lost its checked owner");
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    private Candidate prepareSourceLess(BlockPos from,String eventName){return prepareSourceLess(from,eventName,false);}
    static boolean calibratedAccepts(int input,int frequency){return input==0||input==frequency;}
    private Candidate prepareSourceLess(BlockPos from,String eventName,boolean calibratedBerry){
        return prepareEvent(from,new Vec3(from.x()+.5,from.y()+.5,from.z()+.5),eventName,null,calibratedBerry);
    }
    private Candidate prepareEvent(BlockPos from,Vec3 origin,String eventName,UUID source,boolean calibratedBerry){
        return prepareEvent(from,origin,eventName,source,calibratedBerry,false);
    }
    private Candidate prepareEvent(BlockPos from,Vec3 origin,String eventName,UUID source,boolean calibratedBerry,boolean physicalItemGround){
        // Native NOTE_BLOCK_PLAY, BLOCK_OPEN/CLOSE, BLOCK_ACTIVATE/DEACTIVATE, BLOCK_PLACE and BLOCK_CHANGE radius 16. Require every chunk in the source
        // dispatch cube to be held and block-ticking. Other sources still require
        // no wool; the actual berry source may prove native rays through held cells.
        CompoundTag receiver=null,shrieker=null;BlockPos target=null;boolean possibleWool=false;
        int minSy=(from.y()-NOTE_POST_RADIUS)>>4,maxSy=(from.y()+NOTE_POST_RADIUS)>>4;
        for(int cx=(from.x()-NOTE_POST_RADIUS)>>4;cx<=(from.x()+NOTE_POST_RADIUS)>>4;cx++)for(int cz=(from.z()-NOTE_POST_RADIUS)>>4;cz<=(from.z()+NOTE_POST_RADIUS)>>4;cz++){
            var pos=new ChunkPos(cx,cz);
            var full=level.full(pos);
            if(!level.blocksTicking(pos)||full.isEmpty()||full.orElseThrow().document()==null)return null;
            var doc=full.orElseThrow().document();
            int potential=occlusionPotential(doc,minSy,maxSy);
            if(potential<0||potential>0&&!calibratedBerry)return null;
            possibleWool|=potential>0;
            Tag entityRows=doc.tag().children().get("block_entities");
            if(entityRows!=null&&!(entityRows instanceof ListTag))return null;
            if(entityRows instanceof ListTag rows)for(Tag raw:rows.elements()){
                if(!(raw instanceof CompoundTag row))return null;
                if(row.children().get("id")!=null&&OTHER.contains(row.children().get("id"))){
                    // Exactly one saved receiver in the source's own column.
                    // Only the actual berry post opts in to known calibration.
                    var f=row.children();
                    if(physicalItemGround&&SHRIEKER.equals(f.get("id"))){
                        if(shrieker!=null||!(f.get("x") instanceof IntTag x)||!(f.get("z") instanceof IntTag z)||
                                (x.value()>>4)!=cx||(z.value()>>4)!=cz||cx!=(from.x()>>4)||cz!=(from.z()>>4))return null;
                        shrieker=row;continue;
                    }
                    if(receiver!=null||(!SENSOR.equals(f.get("id"))&&!(calibratedBerry&&CALIBRATED.equals(f.get("id"))))||
                            !(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return null;
                    target=new BlockPos(x.value(),y.value(),z.value());
                    if(!target.chunk().equals(from.chunk())||target.x()>>4!=cx||target.z()>>4!=cz)return null;
                    receiver=row;
                }
            }
        }
        if(receiver==null||!soleRow(target,receiver)||!aroundTicking(target))return null;
        if(shrieker==null){if(!isolated(target))return null;}
        else{
            // A real item/stone projectile can either resolve its player or
            // prove the complete empty roster. Native GameEventDispatcher
            // excludes shriekers from its listener mask without responsible.
            if(!completeHeadless()&&("minecraft:projectile_land".equals(eventName)?ordinaryProjectileOwner(source)==null:
                    "minecraft:entity_damage".equals(eventName)?!ordinaryDamageSource(source):!ownedItemSource(source)))return null;
            var pair=arrowPair(target,receiver);
            if(pair==null||!pair.row.equals(shrieker)||!readyShrieker(pair))return null;
        }
        boolean calibrated=CALIBRATED.equals(receiver.children().get("id"));
        int radius=calibrated?CALIBRATED_LISTENER_RADIUS:NOTE_LISTENER_RADIUS;
        var st=world.state(target);
        if(st.isEmpty()||!stateMatches(st.getAsInt(),calibrated?CALIBRATED:SENSOR)||!blocks.savedSensorInactive(st.getAsInt()))return null;
        var data=carried(receiver.children().get("listener"),radius);
        if(data==null||data.current!=null||!plausible(data.candidate,target))return null;
        long dx=(long)from.x()-target.x(),dy=(long)from.y()-target.y(),dz=(long)from.z()-target.z();
        if(Math.abs(dx)>radius||Math.abs(dy)>radius||Math.abs(dz)>radius)return null;
        long squared=dx*dx+dy*dy+dz*dz;
        if(squared==0||squared>radius*radius)return null;
        double ox=origin.x()-(target.x()+.5),oy=origin.y()-(target.y()+.5),oz=origin.z()-(target.z()+.5);
        float distance=(float)Math.sqrt(ox*ox+oy*oy+oz*oz);
        if(distance<1||distance>radius)return null;
        if(possibleWool){
            // Only the actual berry post accepts a native ray proof through
            // the already checked held stock region. Unknown cells fail closed.
            int occluded=LiveBerryOcclusion.allSix(from,target,p->{
                var cell=world.state(p);
                if(cell.isEmpty())return -1;
                return occludingStockBlock(R.blockName(R.blockType(cell.getAsInt())))?1:0;
            });
            if(occluded!=0)return null;
        }
        int frequency=LiveGameEvents.frequency(eventName);
        if(calibrated){
            var input=blocks.isolatedCalibratedBackSignal(target,st.getAsInt());
            if(input.isEmpty()||!calibratedAccepts(input.getAsInt(),frequency))return null;
        }
        long now=world.gameTime();
        if(data.candidate!=null&&!takesCandidate(data.chosenAt,now,data.candidate.distance,data.candidate.frequency,distance,frequency))return null;
        var raw=new LinkedHashMap<String,Tag>();
        raw.put("game_event",new StringTag(eventName));raw.put("distance",new FloatTag(distance));
        raw.put("pos",new ListTag(6,List.of(new DoubleTag(origin.x()),new DoubleTag(origin.y()),new DoubleTag(origin.z()))));
        if(source!=null)raw.put("source",LiveItemEntities.uuidTag(source));
        var event=new Event(new CompoundTag(raw),origin,distance,frequency);
        return new Candidate(target,receiver,tag(null,0,event,now));
    }

    Candidate bellPoweredCandidate(BlockPos pos,int expected){
        if(particle==null||world.state(pos).orElse(-1)!=expected||
                !calcite.world.StockBellShape.handles(expected)||!blocks.bells.held(pos)||
                !"false".equals(blocks.prop(expected,"powered")))return null;
        return prepareSourceLess(pos,"minecraft:block_change");
    }

    /** Projectile.tick names its actual owner, not the projectile UUID.
     * A native ownerless shot is source-less; both use the same physical
     * isolated receiver, after the body's already-asked cache read. */
    void postProjectileShoot(LiveItemPhysics.ProjectileShoot shot){
        if(particle==null)return;
        var origin=shot.feet();var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(from,origin,"minecraft:projectile_shoot",shot.owner(),false);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock projectile shoot lost its checked listener");
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    /** Native movement restitution emitted BOUNCE before the later
     * equal-frequency HIT_GROUND. Candidate selection itself decides ties. */
    void postItemBounce(LiveItemPhysics.ItemBounce bounce){
        if(particle==null)return;
        var origin=bounce.feet();var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(from,origin,"minecraft:bounce",bounce.source(),false,true);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock item bounce lost its checked listener");
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    /** Structural witness for the existing dry active slime's actual
     * movement events: one ordinary same-column sensor, optionally its
     * exact headless nonresponsible shrieker neighbor. No arbitrary
     * receiver, wool, resonance or missing full/block-ticking owner. */
    boolean stockSlimeReceiver(Vec3 origin){
        if(particle==null)return false;
        var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        BlockPos target=null;CompoundTag receiver=null,shrieker=null;
        int minSy=(from.y()-NOTE_POST_RADIUS)>>4,maxSy=(from.y()+NOTE_POST_RADIUS)>>4;
        for(int cx=(from.x()-NOTE_POST_RADIUS)>>4;cx<=(from.x()+NOTE_POST_RADIUS)>>4;cx++)for(int cz=(from.z()-NOTE_POST_RADIUS)>>4;cz<=(from.z()+NOTE_POST_RADIUS)>>4;cz++){
            var column=new ChunkPos(cx,cz);var full=level.full(column);
            if(!level.blocksTicking(column)||full.isEmpty()||full.orElseThrow().document()==null)return false;
            var doc=full.orElseThrow().document();
            if(occlusionPotential(doc,minSy,maxSy)!=0)return false;
            var rows=doc.tag().children().get("block_entities");
            if(rows==null)continue;
            if(!(rows instanceof ListTag list))return false;
            for(var raw:list.elements()){
                if(!(raw instanceof CompoundTag row)||
                        !(row.children().get("x") instanceof IntTag x)||!(row.children().get("y") instanceof IntTag y)||!(row.children().get("z") instanceof IntTag z))return false;
                var pos=new BlockPos(x.value(),y.value(),z.value());
                if(!pos.chunk().equals(from.chunk())||pos.x()>>4!=cx||pos.z()>>4!=cz)return false;
                if(SHRIEKER.equals(row.children().get("id"))&&completeHeadless()){
                    if(shrieker!=null)return false;shrieker=row;continue;
                }
                if(receiver!=null||!SENSOR.equals(row.children().get("id")))return false;
                target=pos;receiver=row;
            }
        }
        if(receiver==null||!soleRow(target,receiver)||!aroundTicking(target))return false;
        if(shrieker==null){if(!isolated(target))return false;}
        else{
            var pair=arrowPair(target,receiver);
            if(pair==null||!pair.row.equals(shrieker)||!readyShrieker(pair))return false;
        }
        int state=world.state(target).orElse(-1);
        if(state<0||!stateMatches(state,SENSOR))return false;
        var data=carried(receiver.children().get("listener"),NOTE_LISTENER_RADIUS);
        return data!=null&&plausible(data.candidate,target)&&plausible(data.current,target);
    }
    /** Actual source-bearing HIT_GROUND or stock STEP. Body already made its cache
     * query. The isolated physical receiver is discovered now, without
     * issuing a second getChunkNow for the post. */
    void postBodyGround(LiveItemPhysics.GroundLanding event){
        if(particle==null)return;
        var origin=event.feet();
        var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        boolean headlessMovement=completeHeadless()&&("minecraft:step".equals(event.event())||"minecraft:splash".equals(event.event()));
        var candidate=prepareEvent(from,origin,event.event(),event.source(),false,"minecraft:hit_ground".equals(event.event())||headlessMovement);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock ground event lost its checked listener");
        }catch(IOException e){throw new UncheckedIOException(e);}
    }

    /** Actual native nonlethal resident health loss. The body already
     * asked the dispatcher cache in Living.actuallyHurt's position/order. */
    void postResidentDamage(LiveItemPhysics.ResidentDamagePost event){
        if(particle==null||!ordinaryDamageSource(event.source()))return;
        var origin=event.feet();
        var from=new BlockPos(floor(origin.x()),floor(origin.y()),floor(origin.z()));
        var candidate=prepareEvent(from,origin,"minecraft:entity_damage",event.source(),false,true);
        if(candidate==null)return;
        try{
            if(!commitArrowLand(candidate))throw new IOException("stock resident health-loss post lost its checked listener");
        }catch(IOException e){throw new UncheckedIOException(e);}
    }
    /** Existing checked same-column ordinary sensor, with the actual
     * source-bearing hit receipt added instead of a source-less post. */
    Candidate prepareArrowLand(BlockPos hit,UUID source,UUID owner,long time){
        if(particle==null||source==null||time!=world.gameTime())return null;
        int state=world.state(hit).orElse(-1);
        if(state<0||!R.commandText(state).equals("minecraft:stone"))return null;
        UUID ordinary=ordinaryProjectileOwner(source);
        if(ordinary!=null&&!ordinary.equals(owner))return null;
        var prepared=ordinary==null&&!completeHeadless()?prepareSourceLess(hit,"minecraft:projectile_land"):
                prepareEvent(hit,new Vec3(hit.x()+.5,hit.y()+.5,hit.z()+.5),"minecraft:projectile_land",source,false,true);
        if(prepared==null)return null;
        var data=carried(prepared.listener(),8);
        if(data==null||data.current!=null||data.candidate==null||data.candidate.frequency!=2||data.chosenAt!=time)return null;
        var event=data.candidate;var raw=new LinkedHashMap<>(event.raw.children());
        raw.put("source",LiveItemEntities.uuidTag(source));
        if(owner!=null)raw.put("projectile_owner",LiveItemEntities.uuidTag(owner));
        return new Candidate(prepared.target(),prepared.expected(),
                tag(null,0,new Event(new CompoundTag(raw),event.from,event.distance,2),time));
    }
    Candidate prepareEntityProjectileLand(Vec3 at,UUID source,UUID owner,long time){
        if(particle==null||source==null||time!=world.gameTime())return null;
        var from=new BlockPos(floor(at.x()),floor(at.y()),floor(at.z()));
        if(world.state(from).orElse(-1)!=0)return null;
        UUID ordinary=ordinaryProjectileOwner(source);
        if(ordinary!=null&&!ordinary.equals(owner))return null;
        var prepared=prepareEvent(from,at,"minecraft:projectile_land",source,false,true);
        if(prepared==null)return null;
        var data=carried(prepared.listener(),8);
        if(data==null||data.current!=null||data.candidate==null||data.candidate.frequency!=2||data.chosenAt!=time)return null;
        var e=data.candidate;var raw=new LinkedHashMap<>(e.raw.children());
        if(owner!=null)raw.put("projectile_owner",LiveItemEntities.uuidTag(owner));
        return new Candidate(prepared.target(),prepared.expected(),tag(null,0,new Event(new CompoundTag(raw),e.from,e.distance,2),time));
    }
    private boolean ordinaryDamageSource(UUID source){
        return source!=null&&arrowItems!=null&&!level.hasRegisteredPlayers()&&arrowItems.ordinaryResidentDamageSource(source);
    }
    /** Both native posts have their own physical source footprint. Only
     * admit the same known listener cut for both; ENTITY_DAMAGE's victim
     * source and PROJECTILE_LAND's projectile source compete in native order. */
    LiveItemEntities.OrderedProjectileLand prepareDamagingFireballLand(Vec3 hit,Vec3 victim,UUID source,UUID owner,UUID damaged,long time){
        if(particle==null||source==null||source.equals(damaged)||time!=world.gameTime()||!ordinaryDamageSource(damaged))return null;
        var at=new BlockPos(floor(victim.x()),floor(victim.y()),floor(victim.z()));
        var damage=prepareEvent(at,victim,"minecraft:entity_damage",damaged,false,true);
        var land=prepareEntityProjectileLand(hit,source,owner,time);
        if(damage==null||land==null||!damage.target().equals(land.target())||!damage.expected().equals(land.expected()))return null;
        var d=carried(damage.listener(),8);var l=carried(land.listener(),8);
        if(d==null||l==null||d.current!=null||l.current!=null||d.candidate==null||l.candidate==null||
                d.candidate.frequency!=7||l.candidate.frequency!=2||d.chosenAt!=time||l.chosenAt!=time)return null;
        var first=new LiveItemEntities.ArrowLandPost(damage);
        if(!takesCandidate(d.chosenAt,time,d.candidate.distance,d.candidate.frequency,l.candidate.distance,l.candidate.frequency))
            return new LiveItemEntities.OrderedProjectileLand(first,null);
        // The second write's expected row is the actual first write, not
        // the pre-impact image. On refusal the source retains that exact
        // ordered continuation instead of running damage or either post again.
        var afterDamage=new LinkedHashMap<>(damage.expected().children());afterDamage.put("listener",damage.listener());
        return new LiveItemEntities.OrderedProjectileLand(first,new LiveItemEntities.ArrowLandPost(
                new Candidate(land.target(),new CompoundTag(afterDamage),land.listener())));
    }
    boolean commitArrowLand(Candidate candidate)throws IOException{
        var p=candidate.target();int state=world.state(p).orElse(-1);
        if(state<0||!blocks.savedOrdinarySensorInactive(state)||
                world.blockEntity(p).filter(candidate.expected()::equals).isEmpty()||
                !soleRow(p,candidate.expected()))return false;
        if(!world.blockEntityField(p,"listener",candidate.listener()))
            throw new IOException("saved arrow landing candidate lost its checked owner");
        return true;
    }

    /** Resolve only the known physical ordinary arrow's owner. The saved
     * owner UUID alone is not proof of an admitted game-source identity. */
    private LiveEmbeddedArrows.ResponsibleSource arrowSource(Event e){
        if(arrowItems==null||arrowOnline.isEmpty())return null;
        var f=e.raw.children();
        UUID source=calcite.game.EntityUuids.read(f.get("source"));
        UUID stored=calcite.game.EntityUuids.read(f.get("projectile_owner"));
        if(source==null)return null;
        for(var known:arrowItems.responsibleArrowSources(world.gameTime(),arrowOnline))
            if(source.equals(known.uuid()))return stored==null||stored.equals(known.owner())?known:null;
        return null;
    }
    private boolean arrowResponsible(Event e){return arrowSource(e)!=null;}
    /** The native shrieker's responsible-source cut already includes owned
     * thrown items and non-arrow projectiles. Resolve their actual live or
     * retained identity against the same admitted online roster. This does
     * not widen the existing paired-arrow sensor emission witness. */
    private boolean isolatedOtherResponsible(Event event){
        if(arrowItems==null||arrowOnline.isEmpty())return false;
        var f=event.raw.children();UUID source=calcite.game.EntityUuids.read(f.get("source"));
        UUID stored=calcite.game.EntityUuids.read(f.get("projectile_owner"));if(source==null)return false;
        long now=world.gameTime();int matches=0;
        // A physically resolved arrow with that UUID is never reinterpreted
        // as another body, even when its supplied projectile owner differs.
        for(var a:arrowItems.responsibleArrowSources(now,arrowOnline))if(source.equals(a.uuid()))return false;
        for(var item:arrowItems.responsibleItemSources(now,arrowOnline))if(source.equals(item.uuid())){
            if(stored!=null)return false;matches++;
        }
        for(var shot:arrowItems.responsibleSnowballSources(now,arrowOnline))if(source.equals(shot.uuid())){
            if(stored!=null&&!stored.equals(shot.owner()))return false;matches++;
        }
        for(var shot:arrowItems.responsibleFireworkSources(now,arrowOnline))if(source.equals(shot.uuid())){
            if(stored!=null&&!stored.equals(shot.owner()))return false;matches++;
        }
        for(var shot:arrowItems.responsibleSmallFireballSources(now,arrowOnline))if(source.equals(shot.uuid())){
            if(stored!=null&&!stored.equals(shot.owner()))return false;matches++;
        }
        return matches==1;
    }
    private void carriedParticles(BlockPos pos,Event event,int delay,boolean select){
        if(select)particle.send(event.from,pos,delay);
        if(!reloaded.contains(pos)){
            int initial=(int)event.distance;
            double alpha=1.0-(double)delay/initial;
            var from=event.from;
            var next=new Vec3(from.x()+alpha*(pos.x()+.5-from.x()),from.y()+alpha*(pos.y()+.5-from.y()),from.z()+alpha*(pos.z()+.5-from.z()));
            if(particle.send(next,pos,delay))reloaded.add(pos);
        }
    }
    private record ArrowPair(BlockPos receiver,CompoundTag row){}
    /** Exactly two saved listener owners and all needed source cells held.
     * Refuse a third listener, wool, a resonator, or unsupported geometry. */
    private ArrowPair arrowPair(BlockPos source,CompoundTag sourceRow){
        if(!aroundTicking(source)||!soleRow(source,sourceRow))return null;
        var sourceId=sourceRow.children().get("id");
        Tag wanted=SENSOR.equals(sourceId)?SHRIEKER:SHRIEKER.equals(sourceId)?SENSOR:null;
        if(wanted==null)return null;
        var at=source;
        int minSy=(at.y()-NOTE_POST_RADIUS)>>4,maxSy=(at.y()+NOTE_POST_RADIUS)>>4;
        ArrowPair pair=null;
        int sourceRows=0;
        for(int cx=(at.x()-NOTE_POST_RADIUS)>>4;cx<=(at.x()+NOTE_POST_RADIUS)>>4;cx++)
            for(int cz=(at.z()-NOTE_POST_RADIUS)>>4;cz<=(at.z()+NOTE_POST_RADIUS)>>4;cz++){
                var col=new ChunkPos(cx,cz);var full=level.full(col);
                if(!level.blocksTicking(col)||full.isEmpty()||full.get().document()==null)return null;
                var doc=full.get().document();
                if(occlusionPotential(doc,minSy,maxSy)!=0)return null;
                var tag=doc.tag().children().get("block_entities");
                if(tag==null)continue;
                if(!(tag instanceof ListTag entries))return null;
                for(var raw:entries.elements()){
                    if(!(raw instanceof CompoundTag row))return null;
                    var f=row.children();if(f.get("id")==null||!OTHER.contains(f.get("id")))continue;
                    if(!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return null;
                    var p=new BlockPos(x.value(),y.value(),z.value());
                    if(p.equals(source)){
                        if(!row.equals(sourceRow)||++sourceRows!=1)return null;
                    }else{
                        if(pair!=null||!wanted.equals(f.get("id"))||!p.chunk().equals(source.chunk())||
                                p.x()>>4!=cx||p.z()>>4!=cz)return null;
                        pair=new ArrowPair(p,row);
                    }
                }
            }
        if(sourceRows!=1||pair==null||!aroundTicking(pair.receiver)||!soleRow(pair.receiver,pair.row))return null;
        long dx=(long)source.x()-pair.receiver.x(),dy=(long)source.y()-pair.receiver.y(),dz=(long)source.z()-pair.receiver.z();
        if(Math.abs(dx)>8||Math.abs(dy)>8||Math.abs(dz)>8||dx*dx+dy*dy+dz*dz>64)return null;
        var sensor=SENSOR.equals(sourceId)?source:pair.receiver;
        for(var side:Direction.values()){
            int state=world.state(side.move(sensor)).orElse(-1);
            if(state<0||R.commandText(state).equals("minecraft:amethyst_block"))return null;
        }
        return pair;
    }

    private boolean ownedItemSource(UUID source){
        if(arrowItems==null||source==null||arrowOnline.isEmpty())return false;
        int n=0;long now=world.gameTime();
        for(var item:arrowItems.responsibleItemSources(now,arrowOnline))if(source.equals(item.uuid()))n++;
        if(n!=1)return false;
        for(var a:arrowItems.responsibleArrowSources(now,arrowOnline))if(source.equals(a.uuid()))return false;
        for(var p:arrowItems.responsibleSnowballSources(now,arrowOnline))if(source.equals(p.uuid()))return false;
        for(var p:arrowItems.responsibleFireworkSources(now,arrowOnline))if(source.equals(p.uuid()))return false;
        for(var p:arrowItems.responsibleSmallFireballSources(now,arrowOnline))if(source.equals(p.uuid()))return false;
        return true;
    }
    private UUID ordinaryProjectileOwner(UUID source){
        if(arrowItems==null||source==null||arrowOnline.isEmpty())return null;
        long now=world.gameTime();UUID owner=null;
        for(var p:arrowItems.responsibleSnowballSources(now,arrowOnline))if(source.equals(p.uuid())){
            if(owner!=null)return null;owner=p.owner();
        }
        for(var p:arrowItems.responsibleSmallFireballSources(now,arrowOnline))if(source.equals(p.uuid())){
            if(owner!=null)return null;owner=p.owner();
        }
        if(owner==null)return null;
        for(var p:arrowItems.responsibleArrowSources(now,arrowOnline))if(source.equals(p.uuid()))return null;
        for(var p:arrowItems.responsibleFireworkSources(now,arrowOnline))if(source.equals(p.uuid()))return null;
        for(var p:arrowItems.responsibleItemSources(now,arrowOnline))if(source.equals(p.uuid()))return null;
        return owner;
    }
    private boolean ordinaryProjectileReceipt(Event event,Vec3 contact){return ordinaryProjectileReceipt(event,contact,false);}
    private boolean ordinaryProjectileReceipt(Event event,Vec3 contact,boolean entityOnly){
        if(arrowItems==null)return false;
        var fields=event.raw.children();UUID source=calcite.game.EntityUuids.read(fields.get("source")),
                stored=calcite.game.EntityUuids.read(fields.get("projectile_owner"));
        UUID owner=ordinaryProjectileOwner(source);
        return owner!=null&&owner.equals(stored)&&arrowItems.projectileGoneContact(source,owner,contact,world.gameTime(),entityOnly);
    }
    private boolean readyShrieker(ArrowPair pair){
        var f=pair.row.children();int state=world.state(pair.receiver).orElse(-1);
        if(state<0||!blocks.savedShriekerInactive(state)||!(f.get("warning_level") instanceof IntTag warning)
                ||warning.value()<0||warning.value()>4)return false;
        var data=carried(f.get("listener"),8,true);
        return data!=null&&data.current==null&&data.candidate==null;
    }
    private Candidate pairedTendrils(BlockPos sensor,CompoundTag row,Event arrived,int state){
        if(!blocks.savedOrdinarySensorInactive(state)||arrived.frequency!=2)return null;
        var fields=arrived.raw.children();var type=fields.get("game_event");
        UUID source=calcite.game.EntityUuids.read(fields.get("source")),owner=null;
        if(new StringTag("minecraft:projectile_land").equals(type)){
            var arrow=arrowSource(arrived);
            if(arrow==null){
                if(!ordinaryProjectileReceipt(arrived,arrived.from))return null;
            }else if(!arrowItems.embeddedArrowSourceContact(arrow.uuid(),arrived.from,world.gameTime()))return null;
            var hit=new BlockPos(floor(arrived.from.x()),floor(arrived.from.y()),floor(arrived.from.z()));
            int hitState=world.state(hit).orElse(-1);
            if((hitState<0||!R.commandText(hitState).equals("minecraft:stone"))&&
                    (arrow!=null||!ordinaryProjectileReceipt(arrived,arrived.from,true)))return null;
            owner=arrow==null?calcite.game.EntityUuids.read(fields.get("projectile_owner")):arrow.owner();
        }else if(!(new StringTag("minecraft:bounce").equals(type)||new StringTag("minecraft:hit_ground").equals(type))||
                fields.containsKey("projectile_owner")||!ownedItemSource(source))return null;
        var pair=arrowPair(sensor,row);if(pair==null||!readyShrieker(pair))return null;
        var target=pair.receiver;var shrieker=pair.row;
        double dx=(double)sensor.x()-target.x(),dy=(double)sensor.y()-target.y(),dz=(double)sensor.z()-target.z();
        float distance=(float)Math.sqrt(dx*dx+dy*dy+dz*dz);
        if(distance<1||distance>8)return null;
        var origin=new Vec3(sensor.x()+.5,sensor.y()+.5,sensor.z()+.5);
        var out=new LinkedHashMap<String,Tag>(Map.of("game_event",new StringTag(TENDRILS),"distance",new FloatTag(distance),
                "pos",new ListTag(6,List.of(new DoubleTag(origin.x()),new DoubleTag(origin.y()),new DoubleTag(origin.z()))),
                "source",LiveItemEntities.uuidTag(source)));
        if(owner!=null)out.put("projectile_owner",LiveItemEntities.uuidTag(owner));
        var raw=new CompoundTag(out);
        return new Candidate(target,shrieker,tag(null,0,new Event(raw,origin,distance,0),world.gameTime()));
    }
    /** A cold persisted tendrils event can still identify its exact ordinary
     * sensor receipt, with its actual active timer and frequency 2. */
    private boolean witnessedTendrilsPair(BlockPos shrieker,CompoundTag row,Event event){
        var pair=arrowPair(shrieker,row);if(pair==null)return false;
        var sensor=pair.receiver;
        if(event.from.x()!=sensor.x()+.5||event.from.y()!=sensor.y()+.5||event.from.z()!=sensor.z()+.5)return false;
        int s=world.state(sensor).orElse(-1);
        if(s<0||!blocks.savedOrdinarySensorActive(s)||!world.hasBlockTick(blocks.blockKind(s),sensor)||
                !new IntTag(2).equals(pair.row.children().get("last_vibration_frequency")))return false;
        var data=carried(pair.row.children().get("listener"),8);
        return data!=null&&data.current==null&&data.candidate==null;
    }

    private boolean completeHeadless(){return completeOrdinaryRoster&&arrowOnline.isEmpty()&&!level.hasRegisteredPlayers();}
    private boolean quietPhysicalPair(BlockPos sensor,CompoundTag row,Event event){
        if(!event.raw.children().containsKey("source"))return false;
        var type=event.raw.children().get("game_event");
        if(event.frequency==7&&new StringTag("minecraft:entity_damage").equals(type)){
            // The actual damaged stock animal is not its projectile's owner
            // and has no mounted player. Native source.responsible is none.
            if(!completeHeadless()&&!ordinaryDamageSource(calcite.game.EntityUuids.read(event.raw.children().get("source"))))return false;
        }else if(!completeHeadless()||!(event.frequency==1&&new StringTag("minecraft:step").equals(type)||
                event.frequency==2&&(new StringTag("minecraft:bounce").equals(type)||new StringTag("minecraft:hit_ground").equals(type)
                ||new StringTag("minecraft:splash").equals(type)||new StringTag("minecraft:projectile_land").equals(type))))return false;
        var pair=arrowPair(sensor,row);
        return pair!=null&&readyShrieker(pair);
    }
    private boolean tickShrieker(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        // Flush pending state + listener transactions before reading the next
        // cut, including a previously deferred activation continuation.
        world.flush();
        var f=row.children();
        if(particle==null||!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var pos=new BlockPos(x.value(),y.value(),z.value());
        if(!pos.chunk().equals(column))return true;
        var current=world.state(pos);var actual=world.blockEntity(pos);
        if(current.isEmpty()||actual.isEmpty()||!blocks.savedOrdinaryShrieker(current.getAsInt())||
                !SHRIEKER.equals(actual.get().children().get("id")))return true;
        row=actual.get();if(!soleRow(pos,row)||!(row.children().get("warning_level") instanceof IntTag warning)||
                warning.value()<0||warning.value()>4)return true;
        var data=carried(row.children().get("listener"),8,true);
        if(data==null||!plausible(data.current,pos)||!plausible(data.candidate,pos))return true;
        Event event=data.current,candidate=data.candidate;int delay=data.travel;long chosen=data.chosenAt;
        boolean select=event==null&&candidate!=null&&chosenBy(chosen,world.gameTime());
        if(select){event=candidate;delay=(int)candidate.distance;candidate=null;chosen=-1;}
        if(event==null)return true;
        boolean responsible=arrowResponsible(event)||isolatedOtherResponsible(event)&&(isolated(pos)||
                (!event.raw.children().containsKey("projectile_owner")&&ownedItemSource(calcite.game.EntityUuids.read(event.raw.children().get("source")))||
                ordinaryProjectileReceipt(event,null))&&witnessedTendrilsPair(pos,row,event));
        // Native shriek_heard always completes the vibration/data change;
        // with a complete empty playing roster no responsible source can
        // be found in any dimension. No actual recipient or warning effect
        // can result. Unknown source with players present remains refused.
        boolean headless=completeHeadless();
        if(!responsible&&!headless)return true;
        int remaining=countDown(delay);boolean arrives=remaining==0&&aroundTicking(pos);
        boolean active=arrives&&responsible&&blocks.savedShriekerInactive(current.getAsInt());
        if(active&&!isolated(pos)&&!witnessedTendrilsPair(pos,row,event))return true;
        final Event selected=event;final int initial=delay;
        Runnable particles=()->carriedParticles(pos,selected,initial,select);
        if(select||remaining!=delay||arrives){
            var next=tag(arrives?null:event,remaining,candidate,chosen);
            if(active){
                if(!blocks.activateSavedShrieker(pos,row,next,current.getAsInt(),particles))
                    throw new IOException("saved ordinary shrieker activation lost its checked owner");
                return true;
            }
            if(!world.blockEntityField(pos,"listener",next))throw new IOException("saved shrieker vibration lost its checked owner");
        }
        // Do not emit even a reload particle until the physical listener
        // update (when one was needed) was accepted.
        particles.run();
        if(select||arrives||delay>0&&remaining>0)touched(pos);
        return true;
    }

    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        var f=row.children();
        Tag id=f.get("id");
        if(SHRIEKER.equals(id))return tickShrieker(column,row);
        boolean calibrated=CALIBRATED.equals(id);
        if(!calibrated&&!SENSOR.equals(id))return false;
        var sensor=calibrated?CALIBRATED:SENSOR;
        if(particle==null||!(f.get("x") instanceof IntTag x)||!(f.get("y") instanceof IntTag y)||!(f.get("z") instanceof IntTag z))return true;
        var pos=new BlockPos(x.value(),y.value(),z.value());
        if(!pos.chunk().equals(column))return true;
        var actual=world.blockEntity(pos);var currentState=world.state(pos);
        if(actual.isEmpty()||currentState.isEmpty()||!stateMatches(currentState.getAsInt(),sensor)||
                !sensor.equals(actual.orElseThrow().children().get("id")))return true;
        row=actual.orElseThrow();if(!soleRow(pos,row))return true;
        var data=carried(row.children().get("listener"),calibrated?16:8);
        if(data==null||!plausible(data.current,pos)||!plausible(data.candidate,pos))return true;
        Event event=data.current, candidate=data.candidate;int delay=data.travel;long chosen=data.chosenAt;
        boolean select=event==null&&candidate!=null&&chosenBy(chosen,world.gameTime());
        if(select){event=candidate;delay=(int)candidate.distance;candidate=null;chosen=-1;}
        if(event==null)return true;
        int remaining=countDown(delay);
        boolean arrives=remaining==0&&aroundTicking(pos);
        boolean active=arrives&&blocks.savedSensorInactive(currentState.getAsInt());
        // Fail closed before the particle, decrement, random or NBT mutation
        // if the unsupported downstream event/resonator path would be needed.
        if(active&&!isolated(pos)&&!quietPhysicalPair(pos,row,event)){
            var receiver=pairedTendrils(pos,row,event,currentState.getAsInt());
            if(receiver==null)return true;
            int power=receivedPower(event.from,pos,false);
            var next=tag(null,0,candidate,chosen);
            final Event selected=event;final int initial=delay;
            if(!blocks.activateSavedSensorTendrils(pos,row,next,power,currentState.getAsInt(),receiver,
                    ()->carriedParticles(pos,selected,initial,select)))
                throw new IOException("paired arrow sensor activation lost the checked receiver");
            return true;
        }
        if(select){
            particle.send(event.from,pos,delay);touched(pos);
        }
        if(!reloaded.contains(pos)){
            int initial=(int)event.distance;
            double alpha=1.0-(double)delay/initial;
            var from=event.from;
            var next=new Vec3(from.x()+alpha*(pos.x()+.5-from.x()),from.y()+alpha*(pos.y()+.5-from.y()),from.z()+alpha*(pos.z()+.5-from.z()));
            if(particle.send(next,pos,delay))reloaded.add(pos);
        }
        boolean changed=select||remaining!=delay||arrives;
        if(changed){
            var next=tag(arrives?null:event,remaining,candidate,chosen);
            if(active){
                int power=receivedPower(event.from,pos,calibrated);
                if(!blocks.activateSavedSensor(pos,row,next,event.frequency,power,currentState.getAsInt()))
                    throw new IOException("saved stock sensor activation lost its checked owner");
            }else if(!world.blockEntityField(pos,"listener",next))
                throw new IOException("saved vibration lost its checked block entity");
        }
        if(arrives||delay>0&&remaining>0)touched(pos);
        return true;
    }

    void tick(Set<BlockPos.ChunkPos> columns)throws IOException{
        for(var column:columns){
            var full=level.full(new ChunkPos(column.x(),column.z()));
            if(full.isEmpty()||full.orElseThrow().document()==null||
                    !(full.orElseThrow().document().tag().children().get("block_entities") instanceof ListTag rows))continue;
            for(var tag:rows.elements())if(tag instanceof CompoundTag row)tickRow(column,row);
        }
    }
}
