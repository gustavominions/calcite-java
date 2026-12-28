package calcite.world;

import calcite.wire.NbtCodec.*;
import java.util.Set;

/** Existing stock jukebox metadata only. No custom song, playlist, insertion,
 * audio, or recording retrieval. The actual song metadata owner resolves item. */
public final class ManagedJukeboxRow {
    private ManagedJukeboxRow(){}
    public static boolean canonical(CompoundTag row){
        var f=row.children();
        if(!f.keySet().equals(Set.of("id","x","y","z","RecordItem"))&&!f.keySet().equals(Set.of("id","x","y","z","RecordItem","ticks_since_song_started")))return false;
        if(!new StringTag("minecraft:jukebox").equals(f.get("id"))||!(f.get("x") instanceof IntTag)||!(f.get("y") instanceof IntTag)||!(f.get("z") instanceof IntTag)||
                !(f.get("RecordItem") instanceof CompoundTag item)||!item.children().keySet().equals(Set.of("id","count"))||
                !(item.children().get("id") instanceof StringTag name)||!name.value().startsWith("minecraft:music_disc_")||!new IntTag(1).equals(item.children().get("count")))return false;
        var clock=f.get("ticks_since_song_started");return clock==null||clock instanceof LongTag ticks&&ticks.value()>=0&&ticks.value()<Long.MAX_VALUE-1;
    }
}
