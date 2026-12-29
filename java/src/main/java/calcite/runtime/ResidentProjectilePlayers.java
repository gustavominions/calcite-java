package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.AuthoritativeMovement;
import java.util.*;
import java.util.function.Supplier;
import calcite.wire.ScalarItemStacks.Stack;

/** Owner-thread player lookups for this turn's projectiles. */
final class ResidentProjectilePlayers {
    record Player(int entity,Aabb box,boolean creative,boolean riding,boolean alive,boolean pickable,Supplier<Stack> mainHand) {}
    private final Map<UUID,Player> players=new LinkedHashMap<>();
    void follow(UUID id,int entity,AuthoritativeMovement.Snapshot player,Supplier<Stack> mainHand){
        var mode=player.profile().mode();
        if(player.loaded())
            players.put(id,new Player(entity,player.box(),mode==AuthoritativeMovement.Mode.CREATIVE,
                    player.profile().posture().riding(),player.profile().body().alive(),player.profile().body().alive()&&mode!=AuthoritativeMovement.Mode.SPECTATOR,mainHand));
        else players.remove(id);
    }
    void forgetPlayer(int entity){players.values().removeIf(player->player.entity()==entity);}
    Player get(UUID uuid){return players.get(uuid);}
    void trace(ResidentProjectileRay ray,UUID excluded){
        for(var entry:players.entrySet()){
            var p=entry.getValue();
            if(p.pickable()&&!entry.getKey().equals(excluded))ray.consider(p.entity(),entry.getKey(),true,p.box());
        }
    }
    boolean empty(){return players.isEmpty();}
    void clear(){players.clear();}
}
