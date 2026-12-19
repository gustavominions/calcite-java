package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Unsigned stock commands available to ordinary cohort players. */
public final class StockPlayerCommands {
    private StockPlayerCommands() {}
    public record World(long seed,String difficulty) {
        public World {
            if(!List.of("peaceful","easy","normal","hard").contains(difficulty))
                throw new IllegalArgumentException("invalid difficulty");
        }
    }

    public static Optional<List<byte[]>> execute(String command,List<PreparedCohortService.Player> players,
            int capacity,boolean feedback,int permission,World world,long gameTime,String dimension,
            Optional<calcite.world.SavedWorldClocks.Clock> clock)throws IOException {
        if(capacity<1||players.size()>capacity)throw new IllegalArgumentException("invalid cohort capacity");
        if(permission<0||permission>4)throw new IllegalArgumentException("invalid operator level");
        if(permission>=2&&(command.equals("seed")||command.equals("difficulty")||
                command.equals("time query gametime")||command.equals("time query time"))) {
            if(command.startsWith("time query ")&&clock.isEmpty()) {
                var failure=new TranslatableText("commands.time.no_default_clock",Optional.empty(),
                        List.of(new TranslatableText.Text(new StringTag(dimension)))).toNbt();
                return Optional.of(List.of(new PlayChatPresentation.SystemMessage(failure,false).encode()));
            }
            if(!feedback)return Optional.of(List.of());
            Tag result;
            if(command.equals("seed")) {
                String seed=Long.toString(world.seed());
                var shown=new CompoundTag(Map.of("text",new StringTag(seed),"color",new StringTag("green"),
                        "insertion",new StringTag(seed),"click_event",new CompoundTag(Map.of(
                                "action",new StringTag("copy_to_clipboard"),"value",new StringTag(seed))),
                        "hover_event",new CompoundTag(Map.of("action",new StringTag("show_text"),
                                "value",new TranslatableText("chat.copy.click").toNbt()))));
                var bracketed=new TranslatableText("chat.square_brackets",Optional.empty(),
                        List.of(new TranslatableText.Text(shown))).toNbt();
                result=new TranslatableText("commands.seed.success",Optional.empty(),
                        List.of(new TranslatableText.Text(bracketed))).toNbt();
            } else if(command.equals("difficulty")) {
                var difficulty=new TranslatableText("options.difficulty."+world.difficulty()).toNbt();
                result=new TranslatableText("commands.difficulty.query",Optional.empty(),
                        List.of(new TranslatableText.Text(difficulty))).toNbt();
            } else if(command.equals("time query time")) {
                var current=clock.orElseThrow();
                result=new TranslatableText("commands.time.query.absolute",Optional.empty(),List.of(
                        new TranslatableText.Text(new StringTag(current.name())),
                        new TranslatableText.Number(new LongTag(current.totalTicks())))).toNbt();
            } else result=new TranslatableText("commands.time.query.gametime",Optional.empty(),
                    List.of(new TranslatableText.Number(new LongTag(gameTime)))).toNbt();
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(result,false).encode()));
        }
        if(command.equals("list")||command.equals("list uuids")) {
            if(!feedback)return Optional.of(List.of());
            boolean ids=command.equals("list uuids");
            var names=new ArrayList<Tag>();
            for(var player:players) {
                Tag name=new StringTag(player.name());
                if(ids)name=new TranslatableText("commands.list.nameAndId",Optional.empty(),List.of(
                        new TranslatableText.Text(name),new TranslatableText.Text(new StringTag(player.id().toString())))).toNbt();
                names.add(name);
            }
            var message=new TranslatableText("commands.list.players",Optional.empty(),List.of(
                    new TranslatableText.Number(new IntTag(players.size())),
                    new TranslatableText.Number(new IntTag(capacity)),new TranslatableText.Text(format(names)))).toNbt();
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
        }
        if(command.equals("help")||command.startsWith("help ")) {
            Optional<List<String>> lines;
            try {
                if(permission>=2&&command.equals("help")) {
                    var all=new ArrayList<>(StockCommandTree.ordinaryHelp(1));
                    all.addAll(List.of("/seed","/difficulty","/time query (time|gametime)"));
                    lines=Optional.of(List.copyOf(all));
                } else if(permission>=2&&command.startsWith("help ")) {
                    lines=switch(command.substring(5)) {
                        case "seed","difficulty","time query time","time query gametime" -> Optional.of(List.of());
                        case "time" -> Optional.of(List.of("/time query (time|gametime)"));
                        case "time query" -> Optional.of(List.of("/time query time","/time query gametime"));
                        default -> StockCommandTree.ordinaryHelp(1,command.substring(5));
                    };
                } else lines=command.equals("help")?Optional.of(StockCommandTree.ordinaryHelp(Math.min(permission,1)))
                        :StockCommandTree.ordinaryHelp(Math.min(permission,1),command.substring(5));
            } catch(calcite.command.CommandParser.UnsupportedArgument unavailable) {
                lines=Optional.empty();
            }
            if(lines.isEmpty()) {
                var failure=new CompoundTag(Map.of("text",new StringTag(""),"color",new StringTag("red"),
                        "extra",new ListTag(10,List.of(new TranslatableText("commands.help.failed").toNbt()))));
                return Optional.of(List.of(new PlayChatPresentation.SystemMessage(failure,false).encode()));
            }
            if(!feedback)return Optional.of(List.of());
            var packets=new ArrayList<byte[]>();
            for(String line:lines.orElseThrow())
                packets.add(new PlayChatPresentation.SystemMessage(new StringTag(line),false).encode());
            return Optional.of(List.copyOf(packets));
        }
        return Optional.empty();
    }

    private static Tag format(List<Tag> names) {
        if(names.isEmpty())return new StringTag("");
        if(names.size()==1)return names.getFirst();
        var extra=new ArrayList<Tag>();
        for(var name:names) {
            if(!extra.isEmpty())extra.add(new CompoundTag(Map.of("text",new StringTag(", "),"color",new StringTag("gray"))));
            extra.add(name instanceof CompoundTag?name:new CompoundTag(Map.of("text",name)));
        }
        return new CompoundTag(Map.of("text",new StringTag(""),"extra",new ListTag(10,extra)));
    }
}
