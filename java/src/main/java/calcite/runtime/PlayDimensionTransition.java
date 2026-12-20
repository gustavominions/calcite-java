package calcite.runtime;

import calcite.game.PlayerInventory;
import calcite.wire.*;
import calcite.world.ChunkPos;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

/**
 * Pure same-connection Play packet plan for the ordinary, owner-authorized absolute dimension
 * transfer. It does not move a player, switch level tickets, change a listener or perform I/O.
 */
public final class PlayDimensionTransition {
    private static final int LEVEL_CHUNKS_LOAD_START=13;
    private static final int CONTENT_ID=PacketRegistry.id(MinecraftProtocol.State.PLAY,
            PacketRegistry.Direction.CLIENTBOUND,"container_set_content");
    private PlayDimensionTransition() {}

    public record Teleport(int id,double x,double y,double z,float yaw,float pitch) {
        public Teleport {
            if(id<0||id==Integer.MAX_VALUE||!Double.isFinite(x)||!Double.isFinite(y)||!Double.isFinite(z)
                    ||Math.abs(x)>30_000_000||Math.abs(y)>20_000_000||Math.abs(z)>30_000_000
                    ||!Float.isFinite(yaw)||!Float.isFinite(pitch)||Math.abs(pitch)>90)
                throw new IllegalArgumentException("invalid ordinary absolute teleport");
        }
        byte[] packet(){
            return PlayJoinBootstrap.writePosition(new PlayJoinBootstrap.PlayerPosition(id,x,y,z,0,0,0,yaw,pitch,0));
        }
    }
    public record Player(int entity,PlayJoinPackets.GameMode mode,Optional<PlayJoinPackets.GameMode> previousMode,
                         Optional<PlayJoinPackets.GlobalPos> lastDeath,int portalCooldown,int permissionLevel,
                         PlayJoinPackets.Abilities abilities,int heldSlot) {
        public Player {
            Objects.requireNonNull(mode);Objects.requireNonNull(previousMode);Objects.requireNonNull(lastDeath);
            Objects.requireNonNull(abilities);
            if(entity<0||portalCooldown<0||permissionLevel<0||permissionLevel>4||heldSlot<0||heldSlot>=PlayerInventory.HOTBAR_SLOTS)
                throw new IllegalArgumentException("invalid dimension-transfer player metadata");
        }
    }
    public record ActiveEffect(int id,int amplifier,int duration,boolean ambient,boolean particles,boolean icon) {
        public ActiveEffect {
            if(id<0||amplifier<0||duration< -1)throw new IllegalArgumentException("invalid active mob effect");
        }
        byte[] packet(int entity)throws ProtocolException{
            int flags=(ambient?1:0)|(particles?2:0)|(icon?4:0); // sendActivePlayerEffects: never blend.
            return PlayMobEffectPackets.write(new PlayMobEffectPackets.Update(entity,id,amplifier,duration,flags));
        }
    }
    /** Optional only when the destination actually rains. */
    public record Rain(float rain,float thunder) {
        public Rain {
            if(!Float.isFinite(rain)||!Float.isFinite(thunder)||rain<0||rain>1||thunder<0||thunder>1)
                throw new IllegalArgumentException("invalid weather levels");
        }
    }
    public record Level(PlayLevelInfoPackets.Border border,PlayLevelInfoPackets.Time time,PlayLevelInfoPackets.Spawn defaultSpawn,
                        Optional<Rain> rain,PlayLevelInfoPackets.TickingState ticking,int steps) {
        public Level {
            Objects.requireNonNull(border);Objects.requireNonNull(time);Objects.requireNonNull(defaultSpawn);
            Objects.requireNonNull(rain);Objects.requireNonNull(ticking);
            if(!Float.isFinite(ticking.rate())||ticking.rate()<=0||steps<0)throw new IllegalArgumentException("invalid tick control");
        }
    }
    /** This bounded path has an ordinary command tree, no boss/waypoint/menu or new entity-pair packets. */
    public record View(CommandTreePacket.Tree commands,List<Integer> oldTracked,Level target,
                       PlayLevelInfoPackets.Content inventory,List<ActiveEffect> effects,List<String> postEffects) {
        public View {
            Objects.requireNonNull(commands);Objects.requireNonNull(target);Objects.requireNonNull(inventory);
            oldTracked=List.copyOf(oldTracked);effects=List.copyOf(effects);postEffects=List.copyOf(postEffects);
            if(oldTracked.size()>65536||effects.size()>256)throw new IllegalArgumentException("dimension transition exceeds local tracking bounds");
            if(inventory.container()!=0||inventory.state()<0||inventory.state()>32767
                    ||inventory.slots().size()!=PlayerInventory.MENU_SLOTS||inventory.carried().count()!=0)
                throw new IllegalArgumentException("ordinary dimension transition needs closed, committed container-zero contents");
        }
    }
    /** Already selected locator-bar links for the travelling player only, in the owner's order. */
    public record WaypointBoundary(List<UUID> oldLinks,List<PlayWaypointPackets.Waypoint> newLinks) {
        public static final WaypointBoundary NONE=new WaypointBoundary(List.of(),List.of());
        public WaypointBoundary {
            oldLinks=List.copyOf(oldLinks);newLinks=List.copyOf(newLinks);
            if(oldLinks.size()>65536||newLinks.size()>65536)throw new IllegalArgumentException("too many waypoint links");
        }
    }

    /** Owner-specific detach/attach and placement side effects belong between these frame groups. */
    public record Plan(List<byte[]> beforeTeleport,List<byte[]> fromTeleport) {
        public Plan {
            beforeTeleport=List.copyOf(beforeTeleport);fromTeleport=List.copyOf(fromTeleport);
        }
        public List<byte[]> packets(){
            var out=new ArrayList<byte[]>(beforeTeleport.size()+fromTeleport.size());
            out.addAll(beforeTeleport);out.addAll(fromTeleport);return List.copyOf(out);
        }

        /** The stock owner replaces only the planned container-zero slot, without appending a second repair. */
        List<byte[]> packetsWithLiveContent(byte[] content)throws ProtocolException {
            var frame=new PacketReader(content);
            if(frame.varInt()!=CONTENT_ID||frame.varInt()!=0)
                throw new ProtocolException("realm transition needs player inventory content");
            var out=new ArrayList<byte[]>(packets());
            int at=-1;
            for(int i=beforeTeleport.size();i<out.size();i++){
                if(new PacketReader(out.get(i)).varInt()!=CONTENT_ID)continue;
                if(at>=0)throw new ProtocolException("realm transition repeated inventory content");
                at=i;
            }
            if(at<0)throw new ProtocolException("realm transition lacks inventory content");
            out.set(at,content);
            return List.copyOf(out);
        }
    }

    /** Same-level travel does not emit a respawn or synchronously reset the chunk view. */
    public static Plan withinDimension(Teleport teleport) {
        return new Plan(List.of(),List.of(teleport.packet()));
    }

    public static Plan pinned(PinnedVanillaRegistrySnapshot snapshot,List<PinnedJoinWire.NamedDimension> catalogue,
                              String from,String to,boolean locked,Player actor,Teleport teleport,View view)throws IOException {
        return pinned(snapshot,catalogue,from,to,locked,actor,teleport,view,WaypointBoundary.NONE);
    }

    public static Plan pinned(PinnedVanillaRegistrySnapshot snapshot,List<PinnedJoinWire.NamedDimension> catalogue,
                              String from,String to,boolean locked,Player actor,Teleport teleport,View view,
                              WaypointBoundary waypoints)throws IOException {
        return ordinary(PinnedJoinWire.dimensions(snapshot,catalogue),from,to,locked,actor,teleport,view,waypoints);
    }

    /** The caller supplies an authoritative catalogue of dimension instances and their pre-resolved type IDs. */
    public static Plan ordinary(List<JoinWirePrefix.Dimension> catalogue,String from,String to,boolean locked,
                                Player actor,Teleport teleport,View view)throws IOException {
        return ordinary(catalogue,from,to,locked,actor,teleport,view,WaypointBoundary.NONE);
    }

    public static Plan ordinary(List<JoinWirePrefix.Dimension> catalogue,String from,String to,boolean locked,
                                Player actor,Teleport teleport,View view,WaypointBoundary waypoints)throws IOException {
        Objects.requireNonNull(waypoints);
        from=SavedPlayerPosition.dimensionId(from);to=SavedPlayerPosition.dimensionId(to);
        if(from.equals(to))throw new ProtocolException("same dimension requires teleport-only plan");
        var names=new HashMap<String,JoinWirePrefix.Dimension>();
        for(var d:List.copyOf(catalogue))if(names.putIfAbsent(d.id(),d)!=null)
            throw new ProtocolException("duplicate dimension instance "+d.id());
        var source=names.get(from);var target=names.get(to);
        if(source==null||source.inactive()||target==null||target.inactive())
            throw new ProtocolException("ordinary transition requires both active dimension instances");
        var overworld=names.get("minecraft:overworld");
        var spawn=new PlayJoinPackets.SpawnInfo(target.typeId(),to,actor.mode(),actor.previousMode(),
                overworld!=null&&overworld.flat(),actor.lastDeath(),actor.portalCooldown(),target.seaLevel());

        var before=new ArrayList<byte[]>(4+view.oldTracked().size()+waypoints.oldLinks().size());
        before.add(PlayRespawnPackets.writeRespawn(PlayRespawnPackets.Respawn.changeDimension(spawn)));
        before.add(PlayJoinPackets.writeDifficulty(new PlayJoinPackets.DifficultyChange(target.difficulty(),locked)));
        before.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(actor.entity(),(byte)(24+actor.permissionLevel()))));
        before.add(CommandTreePacket.write(view.commands()));
        var seen=new HashSet<Integer>();
        for(int entity:view.oldTracked()){
            if(entity==actor.entity()||!seen.add(entity))
                throw new ProtocolException("invalid old-level tracking removal for entity "+entity);
            before.add(PlayEntityPackets.write(new PlayEntityPackets.Remove(List.of(entity))));
        }
        var links=new HashSet<UUID>();
        for(var id:waypoints.oldLinks()){
            if(!links.add(id))throw new ProtocolException("duplicate old-level waypoint");
            before.add(PlayWaypointPackets.write(PlayWaypointPackets.Waypoint.untrack(id)));
        }

        var level=view.target();
        var after=new ArrayList<byte[]>(15+view.effects().size()+waypoints.newLinks().size());
        after.add(teleport.packet());
        var center=ChunkPos.containing(teleport.x(),teleport.z());
        after.add(PlayWorldPackets.writeChunkCenter(new PlayWorldPackets.ChunkCenter(center.x(),center.z())));
        links.clear();
        for(var link:waypoints.newLinks()){
            if(link.operation()!=PlayWaypointPackets.Operation.TRACK||!links.add(link.source()))
                throw new ProtocolException("new-level waypoint must be a distinct track");
            after.add(PlayWaypointPackets.write(link));
        }
        after.add(PlayJoinPackets.writeAbilities(actor.abilities()));
        after.add(PlayLevelInfoPackets.writeBorder(level.border()));
        after.add(PlayLevelInfoPackets.writeTime(level.time()));
        after.add(PlayLevelInfoPackets.writeSpawn(level.defaultSpawn()));
        if(level.rain().isPresent()){
            var weather=level.rain().orElseThrow();
            after.add(event(1,0));after.add(event(7,weather.rain()));after.add(event(8,weather.thunder()));
        }
        after.add(event(LEVEL_CHUNKS_LOAD_START,0));
        after.add(PlayLevelInfoPackets.writeTickingState(level.ticking()));
        after.add(PlayLevelInfoPackets.writeTickingStep(level.steps()));
        after.add(PlayLevelInfoPackets.writeContent(view.inventory()));
        after.add(PlayJoinPackets.writeHeldSlot(actor.heldSlot()));
        seen.clear();
        for(var e:view.effects()){
            if(!seen.add(e.id()))throw new ProtocolException("duplicate active mob effect "+e.id());
            after.add(e.packet(actor.entity()));
        }
        after.add(PlayLevelInfoPackets.writePostEffects(view.postEffects()));
        // The owner resends health/food/XP on its following actual player tick, not here.
        return new Plan(before,after);
    }
    private static byte[] event(int id,float value) {
        return PlayLevelInfoPackets.writeGameEvent(new PlayLevelInfoPackets.GameEvent(id,value));
    }
}
