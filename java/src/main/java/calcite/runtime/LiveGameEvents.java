package calcite.runtime;

import calcite.game.BlockPos;
import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.Consumer;

/** Owner-thread game event delivery to registered local listeners. */
public final class LiveGameEvents {
    public record Event(BlockPos position,String name,int state,int frequency) {}
    private record Listener(BlockPos position,int radius,Consumer<Event> receive) {}
    private final Thread owner=Thread.currentThread();
    private final LinkedHashMap<Object,Listener> listeners=new LinkedHashMap<>();

    /** The caller owns listener lifetime, acceptance rules and any delayed vibration processing. */
    public void register(Object key,BlockPos position,int radius,Consumer<Event> receive) {
        checkOwner();
        if(radius<0)throw new IllegalArgumentException("negative listener radius");
        listeners.put(Objects.requireNonNull(key),new Listener(Objects.requireNonNull(position),radius,Objects.requireNonNull(receive)));
    }
    public void unregister(Object key) { checkOwner(); listeners.remove(key); }

    /** Deliver an event to listeners in range. Listeners decide whether to accept it. */
    public void post(BlockPos position,String name,int state) {
        checkOwner();
        Objects.requireNonNull(position);
        String key=Objects.requireNonNull(name);
        if(key.startsWith("minecraft:"))key=key.substring(10);
        int frequency=frequency(key);
        var event=new Event(position,key.indexOf(':')<0?"minecraft:"+key:key,state,frequency);
        // A listener can change registrations while handling an event.
        for(var listener:java.util.List.copyOf(listeners.values())) {
            double dx=(double)position.x()-listener.position().x();
            double dy=(double)position.y()-listener.position().y();
            double dz=(double)position.z()-listener.position().z();
            if(dx*dx+dy*dy+dz*dz <= (double)listener.radius()*listener.radius())listener.receive().accept(event);
        }
    }

    /** Vanilla vibration frequency, zero for events without a vibration. */
    public static int frequency(String name) {
        String key=name.startsWith("minecraft:")?name.substring(10):name;
        if(key.startsWith("resonate_")) {
            try { int n=Integer.parseInt(key.substring(9)); return n>=1&&n<=15?n:0; }
            catch(NumberFormatException ignored) { return 0; }
        }
        return switch(key) {
            case "step","swim","flap" -> 1;
            case "projectile_land","hit_ground","splash","bounce" -> 2;
            case "item_interact_finish","projectile_shoot","instrument_play" -> 3;
            case "entity_action","elytra_glide","unequip" -> 4;
            case "entity_dismount","equip" -> 5;
            case "entity_interact","shear","entity_mount" -> 6;
            case "entity_damage" -> 7;
            case "drink","eat" -> 8;
            case "container_close","block_close","block_deactivate","block_detach" -> 9;
            case "container_open","block_open","block_activate","block_attach","prime_fuse","note_block_play" -> 10;
            case "block_change" -> 11;
            case "block_destroy","fluid_pickup" -> 12;
            case "block_place","fluid_place" -> 13;
            case "entity_place","lightning_strike","teleport" -> 14;
            case "entity_die","explode" -> 15;
            default -> 0;
        };
    }
    private void checkOwner() {
        if(Thread.currentThread()!=owner)throw new IllegalStateException("game events belong to the world owner");
    }
}
