package calcite.runtime;

import calcite.game.Vec3;
import calcite.game.AuthoritativeMovement.Angles;

/** Command position, not player identity. Shared by caller and real resident
 * positional sources of the existing held-world block owner. */
public record StockCommandPose(String dimension,Vec3 position,Angles facing,double anchorLift) {
    public StockCommandPose {
        if(dimension==null||position==null||facing==null||!Double.isFinite(anchorLift)||anchorLift<0)
            throw new IllegalArgumentException("command pose");
    }
    static StockCommandPose player(PreparedCohortService.Player player){
        return new StockCommandPose(player.dimension(),player.motion().position(),player.motion().facing(),player.commandLocalAnchorLift());
    }
}
