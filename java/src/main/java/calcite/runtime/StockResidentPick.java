package calcite.runtime;

import calcite.game.Vec3;
import java.util.UUID;

/** Immutable actual resident identity for the bounded typed score callback. */
public record StockResidentPick(String dimension,int entity,UUID uuid,Vec3 position,float yaw,float pitch,float eyeHeight) {}
