package calcite.runtime;

import calcite.wire.NbtCodec;
import calcite.wire.PlayJoinPackets;
import calcite.wire.PlayJoinPackets.Difficulty;
import calcite.world.BlockPos;
import java.util.*;

/** Assembles the first Play packets from an already committed, authenticated spawn. */
public final class JoinWirePrefix {
    private JoinWirePrefix() {}
    public record Dimension(String id, int typeId, int seaLevel, Difficulty difficulty, boolean flat, boolean inactive) {
        public Dimension {
            id=SavedPlayerPosition.dimensionId(id);Objects.requireNonNull(difficulty);
            if(typeId<0)throw new IllegalArgumentException("negative dimension type registry id");
        }
    }
    public record Settings(boolean hardcore, int maxPlayers, int chunkRadius, int simulationDistance,
                           boolean reducedDebug, boolean immediateRespawn, boolean limitedCrafting,
                           boolean secureChat, boolean difficultyLocked) {}
    /**
     * Caller supplies the actual ordered world registry (not synthetic defaults). A multiplayer
     * login verified by Mojang always advertises online mode. Dimension order follows the world.
     */
    public static PlayJoinPackets.Prefix of(PlayerPlacement.Join joined, List<Dimension> world, Settings opts) {
        Objects.requireNonNull(joined); Objects.requireNonNull(opts);
        var dims=new LinkedHashMap<String,Dimension>();
        for(var d:List.copyOf(world))if(dims.putIfAbsent(d.id,d)!=null)throw new IllegalArgumentException("duplicate world dimension "+d.id);
        var here=dims.get(joined.dimension());
        if(here==null||here.inactive)throw new IllegalStateException("joined dimension is not active");
        var overworld=dims.get("minecraft:overworld");
        var levelNames=dims.values().stream().filter(d->!d.inactive).map(Dimension::id).toList();
        var data=joined.savedData();
        var fields=data==null ? Map.<String,NbtCodec.Tag>of() : data.children();
        var cooldown=SavedPlayerPosition.number(fields.get("PortalCooldown"));
        var spawn=new PlayJoinPackets.SpawnInfo(here.typeId,here.id,joined.mode(),joined.previousMode(),
                overworld!=null&&overworld.flat,lastDeath(fields.get("LastDeathLocation")),
                cooldown==null?0:cooldown.intValue(),here.seaLevel);
        var join=new PlayJoinPackets.Login(joined.entityId(),opts.hardcore,levelNames,opts.maxPlayers,
                opts.chunkRadius,opts.simulationDistance,opts.reducedDebug,!opts.immediateRespawn,
                opts.limitedCrafting,spawn,true,opts.secureChat);
        return new PlayJoinPackets.Prefix(join,new PlayJoinPackets.DifficultyChange(here.difficulty,opts.difficultyLocked),
                joined.abilities(),joined.selectedSlot());
    }
    private static Optional<PlayJoinPackets.GlobalPos> lastDeath(NbtCodec.Tag tag) {
        if(!(tag instanceof NbtCodec.CompoundTag at)
                || !(at.children().get("dimension") instanceof NbtCodec.StringTag dim)
                || !(at.children().get("pos") instanceof NbtCodec.IntArrayTag packed))return Optional.empty();
        int[] xyz=packed.value();if(xyz.length!=3)return Optional.empty();
        try{return Optional.of(new PlayJoinPackets.GlobalPos(SavedPlayerPosition.dimensionId(dim.value()),new BlockPos(xyz[0],xyz[1],xyz[2])));}
        catch(IllegalArgumentException invalidId){return Optional.empty();}
    }
}
