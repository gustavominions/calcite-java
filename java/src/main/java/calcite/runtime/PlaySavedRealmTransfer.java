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
                                     Angles facing,int viewRadius) {
    public record Anchor(String dimension,int entity) {
        public Anchor {
            dimension=SavedPlayerPosition.dimensionId(dimension);
            if(entity<0)throw new IllegalArgumentException("invalid realm entity ID");
        }
    }
    public PlaySavedRealmTransfer {
        Objects.requireNonNull(registry);Objects.requireNonNull(landing);Objects.requireNonNull(actor);
        Objects.requireNonNull(level);Objects.requireNonNull(facing);
        if(viewRadius<1||viewRadius>PlayerChunkView.VANILLA_MAX_VIEW||!level.oldTracked().isEmpty())
            throw new IllegalArgumentException("invalid clean saved realm view");
    }
    PlayDimensionTransition.Plan plan(Result authenticated,Anchor source,int teleportId)throws IOException {
        if(!landing.matches(authenticated)||source.entity()!=actor.entity())
            throw new ProtocolException("dimension target does not match the active player");
        var p=landing.position();
        return PlayDimensionTransition.pinned(registry,landing.catalogue(),source.dimension(),landing.dimension(),landing.difficultyLocked(),
                actor,new PlayDimensionTransition.Teleport(teleportId,p.x(),p.y(),p.z(),facing.yaw(),facing.pitch()),level);
    }
}
