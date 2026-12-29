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
            var sample=parseSample(in,kind,permission);
            if(sample.isEmpty())return Optional.empty();
            var request=sample.orElseThrow();
            Draw draw;
            if(request.sequence!=null){
                var sequences=access.sequences().orElse(null);
                if(sequences==null)return Optional.empty();
                draw=drawNamed(request,sequences);
            }else{
                String error=rangeError(request);
                if(error!=null)draw=new Draw(0,error);
                else{
                    var value=access.random(bound(request));
                    if(value.isEmpty())return Optional.empty();
                    draw=new Draw(value.getAsInt()+request.lo,null);
                }
            }
            if(!request.roll||draw.error!=null)return Optional.of(valueOutcome(draw,feedback).packets);
            var message=new TranslatableText("commands.random.roll",Optional.empty(),
                    List.of(new TranslatableText.Text(sourceName),number(draw.value),number(request.lo),number(request.hi))).toNbt();
            access.broadcast(List.of(new PlayChatPresentation.SystemMessage(message,false).encode()));
            return Optional.of(List.of());
        } catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    record Sample(boolean roll,String sequence,int lo,int hi) {}
    record SampleOutcome(boolean success,int result,List<byte[]> packets) {}
    private record Draw(int value,String error) {}

    private static Optional<Sample> parseSample(StockCommandInput in,String kind,int permission){
        boolean roll=kind.equals("roll");
        if(!roll&&!kind.equals("value"))return Optional.empty();
        String range=in.take();
        String sequence=in.more()?SavedRandomSequences.canonical(in.take()):null;
        if(in.more()||(sequence!=null&&permission<2))return Optional.empty();
        int at=range.indexOf(".."),lo,hi;
        if(at<0){lo=Integer.parseInt(range);hi=lo;}
        else{
            lo=at==0?Integer.MIN_VALUE:Integer.parseInt(range.substring(0,at));
            hi=at+2==range.length()?Integer.MAX_VALUE:Integer.parseInt(range.substring(at+2));
        }
        return Optional.of(new Sample(roll,sequence,lo,hi));
    }
    /** Only the already-owned level-two named value command, never a reset, broadcast or
     * unkeyed level-random loan, is admitted as a typed storage terminal. */
    static Optional<Sample> parseNamedValue(String command,int permission)throws IOException{
        if(permission<2||permission>4||!command.startsWith("random value ")||!StockCommandInput.valid(command,permission))return Optional.empty();
        try{
            var in=new StockCommandInput(command);in.take();
            return parseSample(in,in.take(),permission).filter(s->!s.roll&&s.sequence!=null);
        }catch(IllegalArgumentException invalid){return Optional.empty();}
    }
    private static int bound(Sample sample){return (int)((long)sample.hi-sample.lo+1);}
    private static String rangeError(Sample sample){
        long span=(long)sample.hi-sample.lo;
        if(span==0)return "commands.random.error.range_too_small";
        if(span>=Integer.MAX_VALUE||span<0)return "commands.random.error.range_too_large";
        return null;
    }
    private static Draw drawNamed(Sample sample,SavedRandomSequences sequences){
        // Native gets/lends the sequence before checking the span. An invalid range can
        // create a sequence, but never consumes a draw or itself marks the sequence dirty.
        sequences.ensure(sample.sequence);
        String error=rangeError(sample);
        return error==null?new Draw(sequences.draw(sample.sequence,bound(sample))+sample.lo,null):new Draw(0,error);
    }
    private static SampleOutcome valueOutcome(Draw draw,boolean feedback)throws IOException{
        return draw.error==null?new SampleOutcome(true,draw.value,
                reply(feedback,false,"commands.random.sample.success",number(draw.value)).orElseThrow()):
                new SampleOutcome(false,0,reply(true,true,draw.error).orElseThrow());
    }
    static SampleOutcome namedValue(Sample sample,SavedRandomSequences sequences,boolean feedback)throws IOException{
        if(sample.roll||sample.sequence==null)throw new IllegalArgumentException("unowned random terminal");
        return valueOutcome(drawNamed(sample,sequences),feedback);
    }
}
