package calcite.runtime;

import calcite.game.AuthoritativeMovement.Mode;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.world.StockGameRules;
import java.util.Map;

public final class PlayerPortalTravelTest {
    private static final PlayerPortalTravel.Kind NETHER=PlayerPortalTravel.Kind.NETHER;
    private static final PlayerPortalTravel.Kind END=PlayerPortalTravel.Kind.END;

    public static void main(String[] args) {
        var traveller=new PlayerPortalTravel.Progress();
        var independent=new PlayerPortalTravel.Progress();
        for (int i=0;i<80;i++) expect(!traveller.tick(NETHER,80),"entered before the 80-tick wait");
        expect(traveller.tick(NETHER,80),"did not enter after the wait");
        traveller.finished(true);
        for (int i=0;i<30;i++) expect(!traveller.tick(NETHER,0),"standing in the exit allowed bounce-back");
        expect(independent.tick(NETHER,0),"one player's cooldown blocked another");
        for (int i=0;i<8;i++) expect(!traveller.tick(null,0),"outside a portal");
        expect(!traveller.tick(NETHER,0),"returned one tick too early");
        for (int i=0;i<9;i++) expect(!traveller.tick(null,0),"outside a portal");
        expect(traveller.tick(NETHER,0),"could not return after the native ten-tick cooldown");

        var interrupted=new PlayerPortalTravel.Progress();
        for (int i=0;i<6;i++) expect(!interrupted.tick(NETHER,8),"early portal");
        expect(!interrupted.tick(null,0),"outside decays four ticks");
        for (int i=0;i<6;i++) expect(!interrupted.tick(NETHER,8),"returned before the remaining wait");
        expect(interrupted.tick(NETHER,8),"partial progress was lost");
        expect(interrupted.tick(END,0),"end portal has no initial wait");
        interrupted.finished(false);
        expect(!interrupted.tick(NETHER,1),"refused transfer counted stale ticks");
        expect(interrupted.tick(NETHER,1),"refused transfer set a cooldown");

        var rules=new StockGameRules(new CompoundTag(Map.of()),false);
        rules.set("players_nether_portal_default_delay",19);
        rules.set("players_nether_portal_creative_delay",5);
        expect(PlayerPortalTravel.waitForNether(rules,Mode.SURVIVAL)==19,"survival delay");
        expect(PlayerPortalTravel.waitForNether(rules,Mode.ADVENTURE)==19,"adventure delay");
        expect(PlayerPortalTravel.waitForNether(rules,Mode.CREATIVE)==5,"creative delay");
        expect(PlayerPortalTravel.waitForNether(rules,Mode.SPECTATOR)==5,"spectator delay");
        rules.set("allow_entering_nether_using_portals",0);
        expect(!PlayerPortalTravel.allowsNetherDestination(rules,"minecraft:the_nether"),"nether entry disabled");
        expect(PlayerPortalTravel.allowsNetherDestination(rules,"minecraft:overworld"),"nether escape still allowed");

        var large=new PlayerPortalTravel.Progress();
        expect(large.tick(NETHER,0),"zero wait");
        expect(!large.tick(NETHER,Integer.MAX_VALUE),"large live rule must not wrap");
        System.out.println("Player portal progress: native wait, partial decay, separate cooldowns and nether rules");
    }

    private static void expect(boolean got,String reason) {
        if(!got)throw new AssertionError(reason);
    }
}
