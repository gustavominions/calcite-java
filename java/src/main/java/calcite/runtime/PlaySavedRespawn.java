package calcite.runtime;

import calcite.game.AuthoritativeMovement;
import calcite.wire.*;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.world.BlockPos;
import calcite.world.ChunkPos;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.*;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/** Narrow original saved-world survival respawn. Combat/loot and optional gameplay adapters are external. */
public record PlaySavedRespawn(SavedWorldStart.WorldRespawn target,PinnedVanillaRegistrySnapshot registry,
                               Optional<PlayJoinPackets.GameMode> previous,CommandTreePacket.Tree commands,
                               int permission,int viewRadius,IntSupplier reserveConstructionEntity,SavedDistanceOwner targetDistance,LongSupplier levelRandom) {
    // Pinned original Registry.sound_event order, independently witnessed from builtin_entries.
    private static final int ANCHOR_DEPLETE=981;
    public PlaySavedRespawn(SavedWorldStart.WorldRespawn target,PinnedVanillaRegistrySnapshot registry,
                            Optional<PlayJoinPackets.GameMode> previous,CommandTreePacket.Tree commands,
                            int permission,int viewRadius,IntSupplier reserveConstructionEntity,SavedDistanceOwner targetDistance){
        this(target,registry,previous,commands,permission,viewRadius,reserveConstructionEntity,targetDistance,null);
    }
    public PlaySavedRespawn {
        Objects.requireNonNull(target);Objects.requireNonNull(registry);Objects.requireNonNull(previous);
        Objects.requireNonNull(commands);Objects.requireNonNull(reserveConstructionEntity);
        if(target.anchor().isPresent()&&(levelRandom==null||targetDistance==null))
            throw new IllegalArgumentException("anchor respawn requires an explicit exclusive destination graph and owner random");
        if(permission<0||permission>4||viewRadius<1||viewRadius>3)throw new IllegalArgumentException("invalid bounded respawn settings");
    }

    Optional<byte[]> depleteSound()throws ProtocolException{
        var anchor=target.anchor();
        if(anchor.isEmpty())return Optional.empty();
        var p=anchor.orElseThrow();
        return Optional.of(new PlaySoundPackets.At(new PlaySoundPackets.Registered(ANCHOR_DEPLETE),PlaySoundPackets.Source.BLOCKS,
                PlaySoundPackets.Position.fromBlocks(p.x(),p.y(),p.z()),1F,1F,levelRandom.getAsLong()).encode());
    }

    List<byte[]> packets(Result verified,PlaySavedRealmTransfer.Anchor from,AuthoritativeMovement.Snapshot deceased,int id)
            throws IOException{
        var landing=target.landing();
        if(!from.permits(verified,landing))
            throw new ProtocolException("ordinary bounded respawn requires its verified saved world");
        int type=registry.networkId("minecraft:dimension_type",landing.dimensionType())
                .orElseThrow(()->new ProtocolException("respawn destination type is not registered"));
        var level=landing.catalogue().stream().filter(d->d.instance().equals(landing.dimension())).findFirst().orElseThrow();
        var old=deceased.position();var next=landing.position();
        var center=ChunkPos.containing(next.x(),next.z());
        var spawn=new PlayJoinPackets.SpawnInfo(type,landing.dimension(),PlayJoinPackets.GameMode.SURVIVAL,previous,level.flat(),
                Optional.of(new PlayJoinPackets.GlobalPos(from.dimension(),new BlockPos((int)Math.floor(old.x()),
                        (int)Math.floor(old.y()),(int)Math.floor(old.z())))),0,level.seaLevel());
        var worldSpawn=target.defaultSpawn();
        var empty=PlayLevelInfoPackets.Stack.empty();
        var out=new ArrayList<byte[]>();
        out.add(PlayJoinPackets.writeAbilities(PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.SURVIVAL)));
        if(target.missing())out.add(PlayLevelInfoPackets.writeGameEvent(new PlayLevelInfoPackets.GameEvent(0,0)));
        out.add(PlayRespawnPackets.writeRespawn(PlayRespawnPackets.Respawn.afterDeath(spawn)));
        out.add(PlayJoinBootstrap.writePosition(new PlayJoinBootstrap.PlayerPosition(id,next.x(),next.y(),next.z(),0,0,0,
                target.facing().yaw(),target.facing().pitch(),0)));
        out.add(PlayLevelInfoPackets.writeSpawn(worldSpawn));
        out.add(PlayJoinPackets.writeDifficulty(new PlayJoinPackets.DifficultyChange(target.difficulty(),target.difficultyLocked())));
        out.add(PlayRespawnPackets.writeExperience(new PlayRespawnPackets.Experience(0,0,0)));
        out.add(PlayLevelInfoPackets.writePostEffects(List.of()));
        out.add(PlayLevelInfoPackets.writeBorder(target.border()));
        out.add(PlayLevelInfoPackets.writeTime(target.time(registry)));
        out.add(PlayLevelInfoPackets.writeSpawn(worldSpawn));
        out.add(PlayLevelInfoPackets.writeGameEvent(new PlayLevelInfoPackets.GameEvent(13,0)));
        out.add(PlayLevelInfoPackets.writeTickingState(new PlayLevelInfoPackets.TickingState(20,false)));
        out.add(PlayLevelInfoPackets.writeTickingStep(0));
        out.add(PlayJoinBootstrap.writeEntityEvent(new PlayJoinBootstrap.EntityEvent(from.entity(),(byte)(24+permission))));
        out.add(CommandTreePacket.write(commands));
        out.add(PlayWorldPackets.writeChunkCenter(new PlayWorldPackets.ChunkCenter(center.x(),center.z())));
        out.add(PlayLevelInfoPackets.writeContent(new PlayLevelInfoPackets.Content(0,1,Collections.nCopies(46,empty),empty)));
        return List.copyOf(out);
    }
}
