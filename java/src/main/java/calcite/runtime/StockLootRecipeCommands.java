package calcite.runtime;

import calcite.command.StockGiveArguments;
import calcite.command.StockPlayerSelectors;
import calcite.command.StockRecipeArguments;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static calcite.runtime.StockCommandFeedback.*;

/** Recipe book commands and block loot delivered to players on the world owner. */
public final class StockLootRecipeCommands {
    private StockLootRecipeCommands() {}
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.TicketedWorld world,PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4)return Optional.empty();
        if(command.startsWith("recipe give ")||command.startsWith("recipe take ")) {
            StockRecipeArguments.Parsed parsed;
            try { parsed=StockRecipeArguments.parse(command); }
            catch(IllegalArgumentException invalid) { return reply(true,true,"command.unknown.argument"); }
            List<PreparedCohortService.Player> targets;
            try { targets=StockPlayerSelectors.select(parsed.selector(),source,players); }
            catch(StockPlayerSelectors.UnsupportedOption invalid) { return unsupported(invalid.getMessage()); }
            if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
            int count=access.editRecipes(targets.stream().map(PreparedCohortService.Player::id).toList(),parsed.give(),parsed.key());
            if(count<0)return reply(true,true,"argument.resource.not_found",text(parsed.key()),text("minecraft:recipe"));
            String action=parsed.give()?"give":"take";
            if(count==0)return reply(true,true,"commands.recipe."+action+".failed",text(targets.getFirst().name()));
            return reply(feedback,false,"commands.recipe."+action+".success."+(targets.size()==1?"single":"multiple"),
                    number(count),targets.size()==1?text(targets.getFirst().name()):number(targets.size()));
        }
        if(!command.startsWith("loot give "))return Optional.empty();
        var in=new StockCommandInput(command);
        in.take();in.take();
        if(!in.more())return reply(true,true,"command.unknown.argument");
        String selector=in.take();
        if(!in.more()||!in.take().equals("mine"))return Optional.empty();
        if(!StockRecipeArguments.validSelector(selector))return reply(true,true,"command.unknown.argument");
        List<PreparedCohortService.Player> targets;
        try { targets=StockPlayerSelectors.select(selector,source,players); }
        catch(StockPlayerSelectors.UnsupportedOption invalid) { return unsupported(invalid.getMessage()); }
        if(targets.isEmpty())return reply(true,true,"argument.entity.notfound.player");
        try {
            var pos=in.position(source);
            calcite.wire.ScalarItemStacks.Stack tool=null;
            if(in.more()) {
                String token=in.take();
                if(token.equals("mainhand")||token.equals("offhand"))tool=access.commandHand(source.id(),token.equals("offhand")).orElse(null);
                else {
                    var parsed=StockGiveArguments.parse("give @s "+token);
                    if(parsed.count()!=1)return reply(true,true,"command.unknown.argument");
                    tool=parsed.item().item()==0?null:parsed.item();
                }
            }
            if(in.more())return reply(true,true,"command.unknown.argument");
            var hooks=world.liveHooks(source.dimension());
            if(hooks.isEmpty())return reply(true,true,"argument.pos.unloaded");
            var state=hooks.orElseThrow().world().state(pos);
            if(state.isEmpty())return reply(true,true,"argument.pos.unloaded");
            var loot=world.blockLoot();
            if(loot.isEmpty())return reply(true,true,"commands.generic.failed");
            var drops=loot.orElseThrow().drops(state.getAsInt(),tool,java.util.concurrent.ThreadLocalRandom.current());
            if(drops.isEmpty())return reply(true,true,"commands.drop.failed");
            var ids=targets.stream().map(PreparedCohortService.Player::id).toList();
            for(var stack:drops)if(!access.give(ids,stack,stack.count()))return reply(true,true,"commands.generic.failed");
            if(drops.size()==1) {
                var stack=drops.getFirst();
                var registry=calcite.wire.ScalarItemStacks.builtin();
                var custom=registry.effective(stack,calcite.wire.ScalarItemStacks.Component.CUSTOM_NAME);
                var itemName=registry.effective(stack,calcite.wire.ScalarItemStacks.Component.ITEM_NAME);
                Tag name=custom instanceof calcite.wire.ScalarItemStacks.ItemLiteral literal?literal.saved():
                        itemName instanceof calcite.wire.ScalarItemStacks.ItemName n?
                                (n.translated()?new TranslatableText(n.text()).toNbt():new StringTag(n.text())):
                                new StringTag(registry.item(stack.item()).key());
                return reply(feedback,false,"commands.drop.success.single",number(stack.count()),new TranslatableText.Text(name));
            }
            return reply(feedback,false,"commands.drop.success.multiple",number(drops.size()));
        } catch(StockGiveArguments.Failure invalid) {
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(invalid.text(),false).encode()));
        } catch(IllegalArgumentException|StockBlockLoot.UnsupportedLoot invalid) {
            return reply(true,true,"commands.generic.failed");
        }
    }
    private static Optional<List<byte[]>> unsupported(String reason)throws IOException {
        var text=new CompoundTag(Map.of("text",new StringTag(reason),"color",new StringTag("red")));
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(text,false).encode()));
    }
}
