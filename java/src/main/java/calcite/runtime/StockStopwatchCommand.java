package calcite.runtime;

import calcite.command.StockSuggestionMatches;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayChatPresentation;
import calcite.wire.PlayCommandSuggestions;
import calcite.wire.TranslatableText;
import calcite.world.SavedWorldStart.StockStopwatchSave;
import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** Native CAL-165 ordinary stopwatch command on the stock saved-data owner. */
public final class StockStopwatchCommand {
    private StockStopwatchCommand(){}
    /** The native success flag and return value, independent of whether feedback is visible. */
    public record Outcome(boolean success,int value,List<byte[]> packets){
        public Outcome {packets=List.copyOf(packets);}
    }

    public static Optional<Outcome> execute(String command,int permission,boolean feedback,
            Optional<StockStopwatchSave> owner,PreparedCohortService.Player source,
            PreparedCohortService.CommandAccess access)throws IOException{
        if(permission<2||permission>4||!command.startsWith("stopwatch ")||owner.isEmpty())return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);in.take();
        try{
            String action=in.take(),id=StockStopwatchSave.canonicalId(in.take());
            double scale=action.equals("query")&&in.more()?decimal(in.take()):1.0;
            if(in.more())return Optional.empty();
            var watches=owner.orElseThrow();
            if(action.equals("create")){
                if(!watches.create(id))return failure("commands.stopwatch.already_exists",id);
                return success(1,feedback,source,access,"commands.stopwatch.create.success",text(id));
            }
            if(action.equals("restart")){
                if(!watches.restart(id))return failure("commands.stopwatch.does_not_exist",id);
                return success(1,feedback,source,access,"commands.stopwatch.restart.success",text(id));
            }
            if(action.equals("remove")){
                if(!watches.remove(id))return failure("commands.stopwatch.does_not_exist",id);
                return success(1,feedback,source,access,"commands.stopwatch.remove.success",text(id));
            }
            if(!action.equals("query"))return Optional.empty();
            var elapsed=watches.elapsedMillis(id);
            if(elapsed.isEmpty())return failure("commands.stopwatch.does_not_exist",id);
            double seconds=seconds(elapsed.getAsLong());
            // Java d2i truncates towards zero and saturates on overflow, as native's java_d2i.
            return success((int)(seconds*scale),feedback,source,access,"commands.stopwatch.query",text(id),
                    new TranslatableText.Number(new DoubleTag(seconds)));
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }

    private static Optional<Outcome> failure(String key,String id)throws IOException{
        return Optional.of(new Outcome(false,0,reply(true,true,key,text(id)).orElseThrow()));
    }
    private static Optional<Outcome> success(int value,boolean feedback,PreparedCohortService.Player source,
            PreparedCohortService.CommandAccess access,String key,TranslatableText.Argument... args)throws IOException{
        if(!feedback)return Optional.of(new Outcome(true,value,List.of()));
        var message=new TranslatableText(key,Optional.empty(),List.of(args)).toNbt();
        if(source!=null&&access!=null){
            var admin=new TranslatableText("chat.type.admin",Optional.empty(),List.of(text(source.name()),
                    new TranslatableText.Text(message))).toNbt();
            var fields=new HashMap<>(admin.children());
            fields.put("color",new StringTag("gray"));fields.put("italic",new ByteTag((byte)1));
            access.notifyAdmins(source.id(),new PlayChatPresentation.SystemMessage(new CompoundTag(fields),false).encode());
        }
        return Optional.of(new Outcome(true,value,List.of(new PlayChatPresentation.SystemMessage(message,false).encode())));
    }
    static double seconds(long elapsed){return (double)elapsed/1000.0;}
    private static double decimal(String input){
        if(!input.matches("-?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)"))throw new IllegalArgumentException("invalid stopwatch number");
        double value=Double.parseDouble(input);
        if(!Double.isFinite(value))throw new IllegalArgumentException("stopwatch number is not finite");
        return value;
    }

    /** MinMaxBounds.Doubles: inclusive, possibly open, comparing seconds not game ticks. */
    record Range(Double min,Double max){
        boolean matches(double seconds){return (min==null||min<=seconds)&&(max==null||seconds<=max);}
    }
    static Range range(String input){
        int dots=input.indexOf("..");
        Double low,high;
        if(dots<0){low=decimal(input);high=low;}
        else{
            low=dots==0?null:decimal(input.substring(0,dots));
            high=dots+2==input.length()?null:decimal(input.substring(dots+2));
        }
        if(low==null&&high==null||low!=null&&high!=null&&low>high)
            throw new IllegalArgumentException("invalid stopwatch range");
        return new Range(low,high);
    }

    /** Named stopwatch arguments, not create; same resource matching as other stock IDs. */
    public static Optional<PlayCommandSuggestions.Response> suggestions(PlayCommandSuggestions.Request request,
            int permission,Optional<StockStopwatchSave> owner)throws IOException{
        if(permission<2||permission>4||owner.isEmpty()||request.command().length()>4096)return Optional.empty();
        String command=request.command();int offset=command.startsWith("/")?1:0,start=-1;
        for(String prefix:List.of("stopwatch query ","stopwatch restart ","stopwatch remove ",
                "execute if stopwatch ","execute unless stopwatch ")){
            if(command.startsWith(prefix,offset)){start=offset+prefix.length();break;}
        }
        if(start<0)return Optional.empty();
        String typed=command.substring(start);
        if(typed.chars().anyMatch(Character::isWhitespace))return Optional.empty();
        var choices=owner.orElseThrow().ids().stream().filter(id->!id.equals(typed)&&StockSuggestionMatches.resource(typed,id))
                .sorted(String.CASE_INSENSITIVE_ORDER.thenComparing(java.util.Comparator.naturalOrder()))
                .limit(PlayCommandSuggestions.MAX_SUGGESTIONS).toList();
        return Optional.of(new PlayCommandSuggestions.Response(request.id(),start,typed.length(),choices));
    }
}
