package calcite.command;

import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.runtime.PreparedCohortService.Player;
import calcite.runtime.StockChatNames;
import calcite.wire.NbtCodec;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Focused checks for permission and missing-context handling in signed messages. */
public final class SignedMessageSelectorsTest {
    private static Player player(String name,int x) {
        var pos=new Vec3(x,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new Player(UUID.nameUUIDFromBytes(name.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                name,x,"minecraft:overworld",motion,0);
    }
    private static NbtCodec.Tag name(Player p) {
        return StockChatNames.player(p.id(),p.name(),Optional.empty(),Optional.empty());
    }
    private static void require(boolean value) { if(!value)throw new AssertionError(); }
    public static void main(String[] args)throws Exception {
        var a=player("Alice",0);var b=player("Bob",5);var players=List.of(a,b);
        require(SignedMessageSelectors.resolve("Hi @a",1,a,players,SignedMessageSelectorsTest::name).isEmpty());
        require(SignedMessageSelectors.resolve("Hi @unknown",2,a,players,SignedMessageSelectorsTest::name).isEmpty());
        var shown=SignedMessageSelectors.resolve("Hi @a!",2,a,players,SignedMessageSelectorsTest::name).orElseThrow();
        require(shown instanceof NbtCodec.CompoundTag c && c.children().containsKey("extra"));
        require(NbtCodec.writeNetwork(shown).length>0);
        for(String unsupported:List.of("@e","@n","@a[team=red]","@a[limit=0]")) {
            try {
                SignedMessageSelectors.resolve(unsupported,2,a,players,SignedMessageSelectorsTest::name);
                throw new AssertionError("accepted "+unsupported);
            } catch(IllegalArgumentException|StockPlayerSelectors.UnsupportedOption expected) {}
        }
        var styled=StockChatNames.player(a.id(),a.name(),Optional.of(new StockChatNames.TeamStyle(
                new NbtCodec.StringTag("["),new NbtCodec.StringTag("]"),Optional.of("red"))),Optional.empty());
        require(styled instanceof NbtCodec.CompoundTag c && c.children().containsKey("hover_event")
                && c.children().containsKey("extra"));
    }
}
