package calcite.runtime;

import calcite.command.StockGiveArguments;
import calcite.command.StockPlayerSelectors;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** The stock give command for supported item components and live player selectors. */
public final class StockGiveCommand {
    private StockGiveCommand() {}
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player source,List<PreparedCohortService.Player> players,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4||!(command.equals("give")||command.startsWith("give ")))return Optional.empty();
        StockGiveArguments.Parsed parsed;
        try{parsed=StockGiveArguments.parse(command);}
        catch(StockGiveArguments.Failure failure){return message(failure.text());}
        List<PreparedCohortService.Player> targets;
        try{targets=StockPlayerSelectors.select(parsed.selector(),source,players);}
        catch(StockPlayerSelectors.UnsupportedOption unsupported) {
            return message(new CompoundTag(Map.of("text",new StringTag(unsupported.getMessage()),"color",new StringTag("red"))));
        }
        if(targets.isEmpty())return message(new TranslatableText("argument.entity.notfound.player").toNbt());
        var item=parsed.item();
        int count=parsed.count();
        var registry=ScalarItemStacks.builtin();
        int max=item.item()!=0&&registry.effective(item,ScalarItemStacks.Component.MAX_STACK_SIZE)
                instanceof ScalarItemStacks.NumberValue n?n.value():1;
        Tag shown=itemName(registry,item);
        if(count>max*100)return message(new TranslatableText("commands.give.failed.toomanyitems",Optional.empty(),
                List.of(new TranslatableText.Number(new IntTag(max*100)),new TranslatableText.Text(shown))).toNbt());
        if(item.item()!=0&&!access.give(targets.stream().map(PreparedCohortService.Player::id).toList(),item,count))
            return message(new TranslatableText("commands.generic.failed").toNbt());
        if(!feedback)return Optional.of(List.of());
        var args=new ArrayList<TranslatableText.Argument>();
        args.add(new TranslatableText.Number(new IntTag(count)));
        args.add(new TranslatableText.Text(shown));
        args.add(targets.size()==1?new TranslatableText.Text(new StringTag(targets.getFirst().name())):
                new TranslatableText.Number(new IntTag(targets.size())));
        return message(new TranslatableText(targets.size()==1?"commands.give.success.single":"commands.give.success.multiple",
                Optional.empty(),args).toNbt());
    }
    private static Tag itemName(ScalarItemStacks registry,ScalarItemStacks.Stack item) {
        var custom=registry.effective(item,ScalarItemStacks.Component.CUSTOM_NAME);
        if(custom instanceof ScalarItemStacks.ItemLiteral text)return text.saved();
        var name=registry.effective(item,ScalarItemStacks.Component.ITEM_NAME);
        if(name instanceof ScalarItemStacks.ItemName n)
            return n.translated()?new TranslatableText(n.text()).toNbt():new StringTag(n.text());
        return new StringTag(registry.item(item.item()).key());
    }
    private static Optional<List<byte[]>> message(Tag text)throws IOException {
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(text,false).encode()));
    }
}
