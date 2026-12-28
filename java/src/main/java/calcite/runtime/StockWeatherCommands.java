package calcite.runtime;

import calcite.command.CommandParser;
import calcite.wire.PlayChatPresentation;
import calcite.wire.NbtCodec;
import calcite.wire.TranslatableText;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalInt;

/** WeatherCommand sets the shared weather bank, using the source level's random when needed. */
public final class StockWeatherCommands {
    private StockWeatherCommands() {}

    public enum Kind {
        CLEAR(12000,180000), RAIN(12000,24000), THUNDER(3600,15600);
        final int minimum,maximum;
        Kind(int minimum,int maximum){this.minimum=minimum;this.maximum=maximum;}
    }

    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,
            PreparedCohortService.Player player,PreparedCohortService.TicketedWorld world,
            PreparedCohortService.CommandAccess access)throws IOException {
        if(permission<2||permission>4)return Optional.empty();
        String[] parts=command.split(" ",-1);
        if(parts.length<2||parts.length>3||!parts[0].equals("weather"))return Optional.empty();
        Kind kind=switch(parts[1]){
            case "clear"->Kind.CLEAR;
            case "rain"->Kind.RAIN;
            case "thunder"->Kind.THUNDER;
            default->null;
        };
        if(kind==null)return Optional.empty();
        OptionalInt duration=OptionalInt.empty();
        if(parts.length==3){
            duration=CommandParser.timeTicks(parts[2],1);
            if(duration.isEmpty())return Optional.empty();
        }
        try{world.changeWeather(player.dimension(),kind,duration);}
        catch(StockWeatherCycle.WeatherCancelled cancelled){
            return Optional.of(List.of(new PlayChatPresentation.SystemMessage(new TranslatableText("command.failed").toNbt(),false).encode()));
        }
        kind=world.sharedWeatherKind(kind);
        if(!feedback)return Optional.of(List.of());
        String key="commands.weather.set."+kind.name().toLowerCase(Locale.ROOT);
        var message=new TranslatableText(key).toNbt();
        var admin=new TranslatableText("chat.type.admin",Optional.empty(),List.of(
                new TranslatableText.Text(new NbtCodec.StringTag(player.name())),new TranslatableText.Text(message))).toNbt();
        var fields=new java.util.HashMap<>(admin.children());
        fields.put("color",new NbtCodec.StringTag("gray"));
        fields.put("italic",new NbtCodec.ByteTag((byte)1));
        access.notifyAdmins(player.id(),new PlayChatPresentation.SystemMessage(new NbtCodec.CompoundTag(fields),false).encode());
        return Optional.of(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
    }
}
