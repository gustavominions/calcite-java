package calcite.runtime;

import calcite.runtime.PreparedCohortService.Player;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/** Focused regression checks for command-local team and rank display context. */
public final class StockChatNamesContextTest {
    private static final Player ALICE=player("Alice",1), BOB=player("Bob",2), CAROL=player("Carol",3);
    private static StringTag text(String value){return new StringTag(value);}
    private static Player player(String name,int id){
        return new Player(new UUID(0,id),name,id,"minecraft:overworld",null,0);
    }
    private static CompoundTag compound(Tag tag){return (CompoundTag)tag;}
    private static ListTag list(Tag tag){return (ListTag)tag;}
    private static Tag field(Tag tag,String key){return compound(tag).children().get(key);}
    private static void require(boolean condition){if(!condition)throw new AssertionError();}
    private static void refused(Supplier<?> operation){
        try{operation.get();throw new AssertionError("accepted invalid context");}
        catch(IllegalArgumentException expected){}
    }
    private static CompoundTag team(String name,List<Tag> members){
        return new CompoundTag(Map.of("Name",text(name),"DisplayName",text("Red Team"),
                "TeamColor",text("red"),"MemberNamePrefix",text("[R]"),
                "MemberNameSuffix",text("!"),"Players",new ListTag(8,members)));
    }
    private static CompoundTag data(Tag... teams){return new CompoundTag(Map.of("Teams",new ListTag(10,List.of(teams))));}
    public static void main(String[] args)throws Exception {
        var players=List.of(ALICE,BOB,CAROL);
        var red=team("red",List.of(text("Alice"),text("Bob"),text("Offline")));
        var context=StockChatNames.context(data(red),players,p->p.id().equals(ALICE.id())
                ?Optional.of(text("[Admin] ")):Optional.empty());
        var alice=context.player(ALICE).orElseThrow();
        require(field(alice,"color").equals(text("red")));
        var nameParts=list(field(alice,"extra")).elements();
        require(field(nameParts.get(0),"text").equals(text("[R]")));
        require(field(nameParts.get(1),"text").equals(text("Alice")));
        require(field(nameParts.get(2),"text").equals(text("!")));
        require(field(field(alice,"click_event"),"command").equals(text("/tell Alice ")));
        require(field(field(alice,"hover_event"),"uuid") instanceof IntArrayTag uuid
                &&uuid.value().length==4&&uuid.value()[3]==1);
        require(field(alice,"insertion").equals(text("Alice")));
        var sender=context.sender(ALICE).orElseThrow();
        var ranked=list(field(sender,"extra")).elements();
        require(field(ranked.get(0),"text").equals(text("[Admin] ")));
        require(ranked.get(1).equals(alice));
        require(context.sender(BOB).equals(context.player(BOB)));
        require(field(context.player(CAROL).orElseThrow(),"text").equals(text("Carol")));
        var team=context.team(ALICE.id()).orElseThrow();
        require(Set.copyOf(team.members()).equals(Set.of(ALICE.id(),BOB.id())));
        require(field(team.displayName(),"translate").equals(text("chat.square_brackets")));
        require(field(team.displayName(),"color").equals(text("red")));
        require(context.team(CAROL.id()).isEmpty());
        require(context.player(player("Unknown",4)).isEmpty());
        require(context.player(new Player(ALICE.id(),"Changed",1,"minecraft:overworld",null,0)).isEmpty());
        require(NbtCodec.writeNetwork(sender).length>0&&NbtCodec.writeNetwork(team.displayName()).length>0);

        var noTeams=StockChatNames.context(new CompoundTag(Map.of()),players,p->Optional.empty());
        require(noTeams.team(ALICE.id()).isEmpty());
        require(noTeams.player(ALICE).equals(noTeams.sender(ALICE)));
        refused(()->StockChatNames.context(data(red,team("blue",List.of(text("Alice")))),players,p->Optional.empty()));
        refused(()->StockChatNames.context(data(red,red),players,p->Optional.empty()));
        refused(()->StockChatNames.context(data(red),List.of(ALICE,ALICE),p->Optional.empty()));
        refused(()->StockChatNames.context(new CompoundTag(Map.of("Teams",text("bad"))),players,p->Optional.empty()));
        var invalidColor=new CompoundTag(Map.of("Name",text("bad"),"TeamColor",text("not_a_color")));
        refused(()->StockChatNames.context(data(invalidColor),players,p->Optional.empty()));
        var invalidPrefix=new CompoundTag(Map.of("Name",text("bad"),"MemberNamePrefix",new IntTag(1)));
        refused(()->StockChatNames.context(data(invalidPrefix),players,p->Optional.empty()));
        var invalidRank=StockChatNames.context(data(red),players,p->Optional.of(new IntTag(1)));
        refused(()->invalidRank.sender(ALICE));
    }
}
