package calcite.runtime;

import calcite.wire.NbtCodec.Tag;
import calcite.wire.PlayChatPresentation;
import calcite.wire.TranslatableText;
import calcite.world.SavedRandomSequences;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import static calcite.runtime.StockCommandFeedback.*;

public final class StockRandomCommand {
    private StockRandomCommand(){}
    public interface Access {
        Optional<SavedRandomSequences> sequences();
        OptionalInt random(int bound);
        void broadcast(List<byte[]> packets)throws IOException;
    }
    public static Optional<List<byte[]>> execute(String command,int permission,boolean feedback,Tag sourceName,
            Access access)throws IOException {
        if(permission<0||permission>4||!command.startsWith("random "))return Optional.empty();
        if(!StockCommandInput.valid(command,permission))return Optional.empty();
        var in=new StockCommandInput(command);
        in.take();
        try {
            String kind=in.take();
            if(kind.equals("reset")) {
                if(permission<2)return Optional.empty();
                var store=access.sequences().orElse(null);
                if(store==null)return Optional.empty();
                var name=in.take();
                boolean all=name.equals("*");
                if(!all)name=SavedRandomSequences.canonical(name);
                Integer seed=in.more()?Integer.valueOf(in.take()):null;
                boolean world=!in.more()||Boolean.parseBoolean(in.take());
                boolean named=!in.more()||Boolean.parseBoolean(in.take());
                if(in.more())return Optional.empty();
                if(all) {
                    if(seed!=null)store.defaults(seed,world,named);
                    return reply(feedback,false,"commands.random.reset.all.success",number(store.clear()));
                }
                if(seed==null)store.reset(name);else store.reset(name,seed,world,named);
                return reply(feedback,false,"commands.random.reset.success",text(name));
            }
            boolean roll=kind.equals("roll");
            if(!roll&&!kind.equals("value"))return Optional.empty();
            String range=in.take();
            String sequence=in.more()?SavedRandomSequences.canonical(in.take()):null;
            if(in.more()||(sequence!=null&&permission<2))return Optional.empty();
            int at=range.indexOf(".."),lo,hi;
            if(at<0){lo=Integer.parseInt(range);hi=lo;}
            else {
                lo=at==0?Integer.MIN_VALUE:Integer.parseInt(range.substring(0,at));
                hi=at+2==range.length()?Integer.MAX_VALUE:Integer.parseInt(range.substring(at+2));
            }
            var sequences=sequence==null?null:access.sequences().orElse(null);
            if(sequence!=null) {
                if(sequences==null)return Optional.empty();
                sequences.ensure(sequence);
            }
            long span=(long)hi-lo;
            if(span==0)return reply(true,true,"commands.random.error.range_too_small");
            if(span>=Integer.MAX_VALUE||span<0)return reply(true,true,"commands.random.error.range_too_large");
            int bound=(int)(span+1);
            OptionalInt draw=sequence==null?access.random(bound):OptionalInt.of(sequences.draw(sequence,bound));
            if(draw.isEmpty())return Optional.empty();
            int value=draw.getAsInt()+lo;
            if(roll) {
                var message=new TranslatableText("commands.random.roll",Optional.empty(),
                        List.of(new TranslatableText.Text(sourceName),number(value),number(lo),number(hi))).toNbt();
                access.broadcast(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
                return Optional.of(List.of());
            }
            return reply(feedback,false,"commands.random.sample.success",number(value));
        } catch(IllegalArgumentException invalid){return Optional.empty();}
    }
}
