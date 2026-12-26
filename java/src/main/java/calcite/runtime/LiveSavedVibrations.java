package calcite.runtime;

import calcite.game.BlockPos;
import calcite.game.FlowingFluid.Direction;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;

import java.io.IOException;
import java.util.*;

/** Held canonical stock sensor data. No incoming listener admission or source attribution. */
final class LiveSavedVibrations {
    private static final StringTag SENSOR=new StringTag("minecraft:sculk_sensor");
    private static final StringTag CALIBRATED=new StringTag("minecraft:calibrated_sculk_sensor");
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
    private static Event event(CompoundTag row,int radius){
        var m=row.children();
        if(!EVENT_KEYS.containsAll(m.keySet())||!(m.get("game_event") instanceof StringTag id)||!id.value().startsWith("minecraft:")
                ||!(m.get("distance") instanceof FloatTag distance)||!Float.isFinite(distance.value())
                ||distance.value()<1||distance.value()>radius||!(m.get("pos") instanceof ListTag list)||list.elementType()!=6
                ||list.elements().size()!=3||!uuid(m.get("source"))||!uuid(m.get("projectile_owner")))return null;
        int freq=LiveGameEvents.frequency(id.value());
        if(freq<=0||freq>15||id.value().startsWith("minecraft:resonate_")&&!id.value().equals("minecraft:resonate_"+freq))return null;
        var from=new Vec3(((DoubleTag)list.elements().get(0)).value(),((DoubleTag)list.elements().get(1)).value(),((DoubleTag)list.elements().get(2)).value());
        if(!Double.isFinite(from.x())||!Double.isFinite(from.y())||!Double.isFinite(from.z()))return null;
        return new Event(row,from,distance.value(),freq);
    }
    private static Carried carried(Tag tag,int radius){
        if(!(tag instanceof CompoundTag c))return null;
        var fields=c.children();
        if(!CARRIED_KEYS.containsAll(fields.keySet())||!(fields.get("selector") instanceof CompoundTag selector)
                ||!(fields.get("event_delay") instanceof IntTag delay)||delay.value()<0)return null;
        var s=selector.children();
        if(!SELECTOR_KEYS.containsAll(s.keySet())||!(s.get("tick") instanceof LongTag tick))return null;
        Event current=fields.get("event") instanceof CompoundTag raw?event(raw,radius):null;
        Event candidate=s.get("event") instanceof CompoundTag raw?event(raw,radius):null;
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

    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        var f=row.children();
        Tag id=f.get("id");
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
        if(active&&!isolated(pos))return true;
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
