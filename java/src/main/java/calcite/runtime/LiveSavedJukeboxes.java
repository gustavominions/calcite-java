package calcite.runtime;

import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.ChunkPos;
import calcite.world.EnvironmentOracle;
import java.io.IOException;
import java.util.*;
import java.util.random.RandomGenerator;

/** Held ordinary saved jukebox metadata/ticks and non-audio control only.
 * No record insertion, song start, playlist or live item admission. */
final class LiveSavedJukeboxes {
    private static final StringTag JUKEBOX=new StringTag("minecraft:jukebox");
    private record Owner(CompoundTag row,EnvironmentOracle.StockJukeboxSong song,boolean coldExpired){}
    private final TicketedStockLevel level;
    private final LivePlayWorld world;
    private final LiveBlockUpdates blocks;
    private final EnvironmentOracle environment;
    private final LiveBlockPublications output;
    private final String dimension;
    private final RandomGenerator random;
    private final Map<BlockPos,Owner> owners=new HashMap<>();
    private final Set<BlockPos.ChunkPos> scanned=new HashSet<>();

    LiveSavedJukeboxes(TicketedStockLevel level,LivePlayWorld world,LiveBlockUpdates blocks,
                        EnvironmentOracle environment,LiveBlockPublications output,String dimension,RandomGenerator random){
        this.level=level;this.world=world;this.blocks=blocks;this.environment=environment;this.output=output;
        this.dimension=dimension;this.random=random;
    }
    private static BlockPos position(CompoundTag row){
        var f=row.children();
        return f.get("x") instanceof IntTag x&&f.get("y") instanceof IntTag y&&f.get("z") instanceof IntTag z
                ?new BlockPos(x.value(),y.value(),z.value()):null;
    }
    private ListTag rows(BlockPos.ChunkPos column){
        var full=level.full(new ChunkPos(column.x(),column.z()));
        if(full.isEmpty()||full.orElseThrow().document()==null)return null;
        return full.orElseThrow().document().tag().children().get("block_entities") instanceof ListTag list?list:null;
    }
    private boolean unique(BlockPos p,CompoundTag expected){
        var list=rows(p.chunk());if(list==null)return false;
        int count=0;
        for(Tag t:list.elements())if(t instanceof CompoundTag row&&p.equals(position(row)))
            if(++count!=1||!row.equals(expected))return false;
        return count==1;
    }
    private boolean ordinary(BlockPos p,CompoundTag row){
        // Plain saved stock jukebox, positively known air above. No playlist
        // or opaque container lifecycle, even for an unsupported block above.
        var state=world.state(p);var above=world.state(p.offset(0,1,0));
        return state.isPresent()&&blocks.name(state.getAsInt()).equals("minecraft:jukebox")&&
                "true".equals(blocks.prop(state.getAsInt(),"has_record"))&&above.isPresent()&&blocks.isAir(above.getAsInt())&&
                !row.children().containsKey("playlist_position")&&world.blockEntity(p).filter(row::equals).isPresent()&&unique(p,row);
    }
    void admit(BlockPos.ChunkPos column){
        if(!scanned.add(column))return;
        var list=rows(column);if(list==null)return;
        for(Tag t:list.elements())if(t instanceof CompoundTag row&&JUKEBOX.equals(row.children().get("id"))){
            var pos=position(row);
            if(pos==null||!pos.chunk().equals(column)||!ordinary(pos,row))continue;
            var song=environment.stockJukeboxSong(row.children().get("RecordItem"));
            if(song.isEmpty())continue;
            var elapsed=row.children().get("ticks_since_song_started");
            if(elapsed!=null&&(!(elapsed instanceof LongTag ticks)||ticks.value()<0))continue;
            boolean cold=elapsed instanceof LongTag ticks&&song.orElseThrow().finished(ticks.value());
            owners.put(pos,new Owner(row,song.orElseThrow(),cold));
        }
    }
    void unload(BlockPos.ChunkPos column){
        scanned.remove(column);owners.keySet().removeIf(at->at.chunk().equals(column));
    }
    private Owner checked(BlockPos pos){
        var owner=owners.get(pos);
        return owner!=null&&ordinary(pos,owner.row)?owner:null;
    }
    int signal(BlockPos pos){
        var owner=checked(pos);
        return owner!=null&&!owner.coldExpired&&owner.row.children().get("ticks_since_song_started") instanceof LongTag ticks&&
                owner.song.playing(ticks.value())?15:0;
    }
    int comparator(BlockPos pos){
        var owner=checked(pos);return owner==null?0:owner.song.comparatorOutput();
    }
    private void update(BlockPos pos,Owner owner,LongTag elapsed)throws IOException{
        boolean wrote=elapsed==null?world.blockEntityFields(pos,Map.of(),Set.of("ticks_since_song_started")):
                world.blockEntityField(pos,"ticks_since_song_started",elapsed);
        if(!wrote)throw new IOException("saved stock jukebox lost the checked clock");
        var next=new LinkedHashMap<>(owner.row.children());
        if(elapsed==null)next.remove("ticks_since_song_started");else next.put("ticks_since_song_started",elapsed);
        owners.put(pos,new Owner(new CompoundTag(next),owner.song,false));
    }
    enum ClockAction { IDLE, STOP, NOTE, ADVANCE }
    static ClockAction action(EnvironmentOracle.StockJukeboxSong song,long elapsed){
        if(!song.playing(elapsed))return ClockAction.IDLE;
        if(song.finished(elapsed))return ClockAction.STOP;
        return elapsed%20==0?ClockAction.NOTE:ClockAction.ADVANCE;
    }
    /** Private metadata phase proof, with the same already checked native
     * row owner and expected non-audio control/visual effect. */
    int managedEffect(BlockPos pos,CompoundTag row)throws IOException{
        var owner=checked(pos);if(owner==null||!owner.row.equals(row))throw new IOException("managed jukebox owner not admitted");
        if(owner.coldExpired||!(row.children().get("ticks_since_song_started") instanceof LongTag ticks))return 0;
        return switch(action(owner.song,ticks.value())){case STOP->1;case NOTE->2;default->0;};
    }
    boolean tickRow(BlockPos.ChunkPos column,CompoundTag row)throws IOException{
        if(!JUKEBOX.equals(row.children().get("id")))return false;
        var pos=position(row);
        if(pos==null||!pos.chunk().equals(column))return true;
        var owner=checked(pos);
        if(owner==null||!owner.row.equals(row)){owners.remove(pos);return true;}
        if(!(row.children().get("ticks_since_song_started") instanceof LongTag ticks))return true;
        long elapsed=ticks.value();
        if(owner.coldExpired){
            // setSongWithoutPlaying on load: an already finished saved clock
            // disappears silently on its first held block entity turn.
            update(pos,owner,null);return true;
        }
        var action=action(owner.song,elapsed);
        if(action==ClockAction.IDLE)return true;
        if(action==ClockAction.STOP){
            update(pos,owner,null);
            output.levelEvent(dimension,pos,1011,0); // stop control only, no playback
            blocks.jukeboxStopped(pos);
            return true;
        }
        // Native note every 20 elapsed ticks, before its clock increments.
        // Durable metadata first: a refused write emits no particle or draw.
        // Same owner turn and unchanged native random position.
        update(pos,owner,new LongTag(elapsed+1));
        if(action==ClockAction.NOTE)output.jukeboxNote(dimension,pos,(float)random.nextInt(4)/24f);
        return true;
    }
    void tick(Set<BlockPos.ChunkPos> columns)throws IOException{
        for(var column:columns){
            var list=rows(column);if(list==null)continue;
            for(Tag raw:list.elements())if(raw instanceof CompoundTag row)tickRow(column,row);
        }
    }
}
