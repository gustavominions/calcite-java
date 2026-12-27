package calcite.runtime;

import calcite.game.Vec3;
import calcite.wire.PlaySoundPackets;
import calcite.world.WorldgenRandom.Legacy;

/** Canonical saved empty-Brain creaking's private native constructor and ambient clock. */
final class StockCreakingIdle {
    private static final ResidentIdleAmbient.Kind AMBIENT=new ResidentIdleAmbient.Kind(
            "minecraft:entity.creaking.ambient",PlaySoundPackets.Source.HOSTILE,1F,80);
    private final Legacy random;
    private final ResidentIdleAmbient ambient=new ResidentIdleAmbient();
    private StockCreakingIdle(Legacy random){this.random=random;}
    static StockCreakingIdle loaded(long seed){
        var r=new Legacy(seed);
        // Body.made insecure UUID; Living.made_drawing (no profession)
        // constructor yaw. Creaking Brain.made initializes NEAREST_LIVING
        // and NEAREST_PLAYERS sensors at scan_rate=20, then a valid empty
        // saved Brain recreates it during readAdditionalSaveData.
        ResidentBodyRandom.uuid(r);r.nextFloat();
        for(int i=0;i<4;i++)r.nextInt(20);
        return new StockCreakingIdle(r);
    }
    ResidentIdleAmbient.Sound tick(Vec3 at,boolean silent){return ambient.tick(AMBIENT,at,random,silent);}
    Legacy.State snapshot(){return random.snapshot();}
}
