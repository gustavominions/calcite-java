package calcite.runtime;

import calcite.game.AuthoritativeMovement.Angles;
import calcite.wire.LoginConfigurationSession.Result;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.ProtocolException;
import calcite.world.SavedWorldStart;
import java.io.IOException;
import java.util.Objects;

/** Explicit owner authorization for one clean transfer to a prevalidated saved destination. */
public record PlaySavedRealmTransfer(PinnedVanillaRegistrySnapshot registry, SavedWorldStart.Landing landing,
                                     PlayDimensionTransition.Player actor, PlayDimensionTransition.View level,
                                     Angles facing,int viewRadius,Anchor source,SavedDistanceOwner targetDistance,
                                     calcite.wire.PlayJoinPackets.DifficultyChange liveDifficulty) {
    public PlaySavedRealmTransfer(PinnedVanillaRegistrySnapshot registry,SavedWorldStart.Landing landing,
                                  PlayDimensionTransition.Player actor,PlayDimensionTransition.View level,
                                  Angles facing,int viewRadius,Anchor source){
        this(registry,landing,actor,level,facing,viewRadius,source,null,null);
    }
    public PlaySavedRealmTransfer(PinnedVanillaRegistrySnapshot registry,SavedWorldStart.Landing landing,
                                  PlayDimensionTransition.Player actor,PlayDimensionTransition.View level,
                                  Angles facing,int viewRadius,Anchor source,SavedDistanceOwner targetDistance){
        this(registry,landing,actor,level,facing,viewRadius,source,targetDistance,null);
    }

    /** Owner credential for one admitted player and their current realm under one world lock. */
    public static final class Anchor {
        private final SavedWorldStart world;
        private final String dimension;
        private final int entity;
        private final Object admission;

        public Anchor(SavedWorldStart world,String dimension,int entity) {
            this(world,dimension,entity,new Object());
        }
        private Anchor(SavedWorldStart world,String dimension,int entity,Object admission) {
            this.world=Objects.requireNonNull(world);
            this.dimension=SavedPlayerPosition.dimensionId(dimension);
            if(entity<0)throw new IllegalArgumentException("invalid realm entity ID");
            this.entity=entity;this.admission=admission;
        }
        public String dimension(){return dimension;}
        public int entity(){return entity;}
        public boolean sameAdmission(Anchor other){return other!=null&&admission==other.admission;}
        boolean permits(Result verified,SavedWorldStart.Landing destination){return destination.matches(verified,world);}
        Anchor arrive(String target){return new Anchor(world,target,entity,admission);}
    }
    public PlaySavedRealmTransfer {
        Objects.requireNonNull(registry);Objects.requireNonNull(landing);Objects.requireNonNull(actor);
        Objects.requireNonNull(level);Objects.requireNonNull(facing);Objects.requireNonNull(source);
        if(viewRadius<1||viewRadius>PlayerChunkView.VANILLA_MAX_VIEW||!level.oldTracked().isEmpty())
            throw new IllegalArgumentException("invalid clean saved realm view");
    }
    PlayDimensionTransition.Plan plan(Result authenticated,Anchor current,int teleportId)throws IOException {
        if(source!=current)throw new ProtocolException("dimension transfer source lease is stale");
        if(!landing.matches(authenticated,current.world)||current.entity()!=actor.entity())
            throw new ProtocolException("dimension target does not match the active player and saved world");
        var p=landing.position();
        var catalogue=landing.catalogue();
        if(liveDifficulty!=null)catalogue=catalogue.stream().map(d->new PinnedJoinWire.NamedDimension(
                d.instance(),d.type(),d.seaLevel(),liveDifficulty.difficulty(),d.flat(),d.inactive())).toList();
        return PlayDimensionTransition.pinned(registry,catalogue,source.dimension(),landing.dimension(),landing.difficultyLocked(),
                actor,new PlayDimensionTransition.Teleport(teleportId,p.x(),p.y(),p.z(),facing.yaw(),facing.pitch()),level);
    }
}
