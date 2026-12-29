package calcite.runtime;

import calcite.pack.ServerFunctions;
import calcite.world.CommandSnbtPrefix;
import calcite.world.SavedScheduledFunctions;
import calcite.wire.NbtCodec.*;
import calcite.wire.TranslatableText;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.io.IOException;
import java.util.List;
import java.util.Optional;

import static calcite.runtime.StockCommandFeedback.*;

/** Execute pack functions through the same owner-thread command dispatcher as player commands. */
public final class StockFunctionCommands {
    @FunctionalInterface public interface Dispatcher {
        Optional<List<byte[]>> run(String command, int permission) throws IOException;
    }
    @FunctionalInterface public interface Arguments {
        Optional<CompoundTag> read(String target, String path) throws IOException;
    }
    /** Native argument-accessor failure before any macro invocation. */
    static final class ArgumentFailure extends RuntimeException {
        final List<byte[]> packets;
        ArgumentFailure(List<byte[]> packets){super(null,null,false,false);this.packets=List.copyOf(packets);}
    }
    /** A full ID and exact source digest identify the running function independently of
     * catalog position or a later catalog with the same number of entries. */
    public record FunctionSite(String id,String sourceSha256,int commandIndex){}
    private static final class Frame {
        final ServerFunctions.Function function;
        final Frame outer;
        volatile int index;
        Frame(ServerFunctions.Function function,Frame outer){this.function=function;this.outer=outer;}
        FunctionSite site(){return new FunctionSite(function.id(),function.sourceSha256(),index);}
    }
    private volatile Frame activeFrame;

    /** Read-only diagnostic, innermost first. No command text or argument values are exposed. */
    public List<FunctionSite> activeFunctions(){
        var result=new ArrayList<FunctionSite>();
        for(Frame frame=activeFrame;frame!=null;frame=frame.outer)result.add(frame.site());
        return List.copyOf(result);
    }
    public static final class FunctionTrace extends Exception {
        private final List<FunctionSite> sites;
        private FunctionTrace(List<FunctionSite> sites){
            super("function execution failed at "+sites.getFirst().id()+" command "+sites.getFirst().commandIndex(),null,false,false);
            this.sites=sites;
        }
        public List<FunctionSite> sites(){return sites;}
    }
    public static Optional<FunctionTrace> trace(Throwable failure){
        var seen=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable,Boolean>());
        for(Throwable at=failure;at!=null&&seen.add(at);at=at.getCause())
            for(Throwable diagnostic:at.getSuppressed())if(diagnostic instanceof FunctionTrace trace)return Optional.of(trace);
        return Optional.empty();
    }

    /** Only a terminal unchecked command-owner failure is a candidate; I/O, permissions,
     * cancellation and VM faults are not proof that a function should be held. */
    public static Optional<FunctionSite> recoverableSite(Throwable failure){
        if(!(failure instanceof RuntimeException))return Optional.empty();
        var seen=java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<Throwable,Boolean>());
        for(Throwable at=failure;at!=null&&seen.add(at);at=at.getCause())
            if(at instanceof IOException||at instanceof SecurityException||at instanceof InterruptedException||
                    at instanceof java.util.concurrent.CancellationException||at instanceof Error)return Optional.empty();
        return trace(failure).map(Trace->Trace.sites().getFirst()).filter(site->site.commandIndex()>0);
    }
    private int depth;
    private int remaining;

    /** Apply schedule commands to the world-owned timer queue. */
    public Optional<List<byte[]>> schedule(String command,int permission,boolean feedback,
            Optional<ServerFunctions> catalog,Optional<SavedScheduledFunctions> schedule,long now)throws IOException {
        if(permission<2||permission>4||!command.startsWith("schedule ")||catalog.isEmpty()||schedule.isEmpty())
            return Optional.empty();
        var in=new StockCommandInput(command);
        try {
            in.take();String action=in.take();var queue=schedule.orElseThrow();
            if(action.equals("clear")) {
                String name=ServerFunctions.canonical(in.take());
                if(in.more())return Optional.empty();
                int count=queue.remove(name);
                return count==0?reply(true,true,"commands.schedule.cleared.failure",text(name)):
                        reply(feedback,false,"commands.schedule.cleared.success",number(count),text(name));
            }
            if(!action.equals("function"))return Optional.empty();
            String name=ServerFunctions.canonical(in.take());
            var resolved=catalog.orElseThrow().resolve(name);
            boolean tag=name.startsWith("#");
            if(!tag&&resolved.isEmpty())return reply(true,true,"arguments.function.unknown",text(name));
            var ticks=calcite.command.CommandParser.timeTicks(in.take(),0);
            if(ticks.isEmpty())return Optional.empty();
            if(ticks.getAsInt()==0)return reply(true,true,"commands.schedule.same_tick");
            if(!tag&&resolved.orElseThrow().getFirst().macro())return reply(true,true,"commands.schedule.macro");
            String mode=in.more()?in.take():"replace";
            if(in.more()||!mode.equals("replace")&&!mode.equals("append"))return Optional.empty();
            long at=Math.addExact(now,ticks.getAsInt());
            if(mode.equals("replace"))queue.remove(name);
            queue.schedule(name,at,new SavedScheduledFunctions.Callback(tag?SavedScheduledFunctions.Kind.FUNCTION_TAG:
                    SavedScheduledFunctions.Kind.FUNCTION,tag?name.substring(1):name));
            return reply(feedback,false,tag?"commands.schedule.created.tag":"commands.schedule.created.function",
                    text(tag?name.substring(1):name),number(ticks.getAsInt()),
                    new calcite.wire.TranslatableText.Number(new calcite.wire.NbtCodec.LongTag(at)));
        } catch(IllegalArgumentException | ArithmeticException invalid){return Optional.empty();}
    }

    /** Run a scheduled or lifecycle tag as the game-loop source; macros without arguments are skipped. */
    public void scheduled(SavedScheduledFunctions.Callback callback,ServerFunctions catalog,Dispatcher dispatcher)throws IOException {
        String name=(callback.kind()==SavedScheduledFunctions.Kind.FUNCTION_TAG?"#":"")+callback.id();
        var resolved=catalog.resolve(name);
        if(resolved.isEmpty())return;
        for(var function:resolved.orElseThrow())if(!function.macro())
            execute("function "+function.id(),2,false,Optional.of(catalog),dispatcher);
    }

    public Optional<List<byte[]>> execute(String command, int permission, boolean feedback,
            Optional<ServerFunctions> catalog, Dispatcher dispatcher) throws IOException {
        return execute(command,permission,feedback,catalog,dispatcher,(target,path)->Optional.empty());
    }
    public Optional<List<byte[]>> execute(String command, int permission, boolean feedback,
            Optional<ServerFunctions> catalog, Dispatcher dispatcher, Arguments resolver) throws IOException {
        return execute(command,permission,feedback,catalog,dispatcher,resolver,null);
    }

    private record Returned(boolean success,int value) {
        private static final Returned FAILURE=new Returned(false,0);
    }
    private static final class FirstReturn {
        Returned value;
    }

    private Optional<List<byte[]>> execute(String command, int permission, boolean feedback,
            Optional<ServerFunctions> catalog, Dispatcher dispatcher, Arguments resolver, FirstReturn returning) throws IOException {
        if (!command.startsWith("function ") || permission < 2 || catalog.isEmpty()) return Optional.empty();
        String rest = command.substring(9).stripLeading();
        int space = rest.indexOf(' ');
        String name = space < 0 ? rest : rest.substring(0, space);
        String tail = space < 0 ? "" : rest.substring(space + 1).strip();
        Optional<CompoundTag> arguments = Optional.empty();
        if (tail.startsWith("with ")) {
            var in=new StockCommandInput(tail);
            in.take();
            if(in.remaining()<2)return Optional.empty();
            String kind=in.take(), id;
            if(kind.equals("block")){
                if(in.remaining()<3||!StockCommandInput.valid(command,permission))return Optional.empty();
                id=String.join(" ",in.take(),in.take(),in.take());
            }else id=in.take();
            String path=in.more()?in.take():null;
            if(in.more())return Optional.empty();
            try{arguments=resolver.read(kind+" "+id,path);}
            catch(ArgumentFailure failed){return Optional.of(failed.packets);}
            if(arguments.isEmpty())return reply(feedback,true,"commands.function.error.argument_not_compound");
        } else if (!tail.isEmpty()) {
            var parsed = CommandSnbtPrefix.read(tail, 0);
            if (parsed.isEmpty() || parsed.get().translation() != null
                    || parsed.get().end() != tail.length() || !(parsed.get().value() instanceof CompoundTag compound))
                return Optional.empty();
            arguments = Optional.of(compound);
        }
        var resolved = catalog.orElseThrow().resolve(name);
        if (resolved.isEmpty()) return reply(feedback, true, name.startsWith("#")
                ? "arguments.function.tag.unknown" : "arguments.function.unknown", text(name.startsWith("#") ? name.substring(1) : name));
        var functions = resolved.orElseThrow();
        if (functions.isEmpty()) return reply(feedback, true, "commands.function.scheduled.no_functions", text(name));
        if (depth >= 64 || depth > 0 && remaining <= 0) return reply(false, true, "commands.function.error");
        if (depth == 0) remaining = 65_536;
        var packets=new ArrayList<byte[]>();
        if(feedback) {
            var scheduled=functions.size()==1
                    ? reply(true,false,"commands.function.scheduled.single",text(functions.getFirst().id()))
                    : reply(true,false,"commands.function.scheduled.multiple",functionList(functions));
            packets.addAll(scheduled.orElseThrow());
        }
        depth++;
        try {
            for (var function : functions) {
                if(catalog.orElseThrow().held(function))continue;
                Frame frame=new Frame(function,activeFrame);
                activeFrame=frame;
                try {
                List<String> lines;
                try { lines = function.instantiate(arguments); }
                catch (IllegalArgumentException invalid) {
                    packets.addAll(reply(feedback,true,"commands.function.error.missing_arguments",text(function.id())).orElseThrow());
                    return Optional.of(List.copyOf(packets));
                }
                for (String line : lines) {
                    frame.index++;
                    if (remaining-- <= 0) return Optional.of(List.copyOf(packets));
                    if (line.equals("return") || line.startsWith("return ")) {
                        Returned result=returnFrom(line,Math.min(permission,2),catalog,dispatcher,resolver);
                        if(returning!=null) {
                            returning.value=result;
                            return Optional.of(List.copyOf(packets));
                        }
                        if(feedback&&result!=null) packets.addAll(reply(true,false,"commands.function.result",
                                text(function.id()),number(result.value())).orElseThrow());
                        break;
                    }
                    // Function output is silent; mutations still use the normal command owners.
                    dispatcher.run(line, Math.min(permission, 2));
                }
                } catch(IOException|RuntimeException|Error failure) {
                    // Retain the original outcome and deepest known site. Never mistake
                    // a normal unsupported command/macro error for a crash.
                    if(!(failure instanceof VirtualMachineError)&&trace(failure).isEmpty())
                        failure.addSuppressed(new FunctionTrace(activeFunctions()));
                    throw failure;
                } finally {activeFrame=frame.outer;}
            }
        } finally {
            depth--;
        }
        // An ordinary function can end without a result; a returning function tag closes
        // with an explicit failure only after every member falls through.
        if(returning!=null)returning.value=Returned.FAILURE;
        return Optional.of(List.copyOf(packets));
    }

    private Returned returnFrom(String line,int permission,Optional<ServerFunctions> catalog,Dispatcher dispatcher,
            Arguments resolver)throws IOException {
        if(line.startsWith("return run ")&&line.length()>11) {
            String nested=line.substring(11);
            if(nested.startsWith("function ")) {
                var result=new FirstReturn();
                execute(nested,permission,false,catalog,dispatcher,resolver,result);
                return result.value;
            }
            // A generic packet-only dispatcher has no result channel.
            dispatcher.run(nested,permission);
            return null;
        }
        return directReturn(line);
    }

    private static Returned directReturn(String line) {
        int start=6;
        while(start<line.length()&&line.charAt(start)==' ')start++;
        if(line.substring(start).equals("fail"))return Returned.FAILURE;
        int digit=start<line.length()&&line.charAt(start)=='-'?start+1:start;
        if(digit==line.length())return null;
        for(int i=digit;i<line.length();i++)if(line.charAt(i)<'0'||line.charAt(i)>'9')return null;
        try { return new Returned(true,Integer.parseInt(line,start,line.length(),10)); }
        catch(NumberFormatException invalid){return null;}
    }

    private static TranslatableText.Text functionList(List<ServerFunctions.Function> functions) {
        var children=new ArrayList<Tag>();
        for(var function:functions) {
            if(!children.isEmpty()) {
                var separator=new HashMap<String,Tag>();
                separator.put("text",new StringTag(", "));
                separator.put("color",new StringTag("gray"));
                children.add(new CompoundTag(separator));
            }
            children.add(new CompoundTag(Map.of("",new StringTag(function.id()))));
        }
        var list=new HashMap<String,Tag>();
        list.put("text",new StringTag(""));
        list.put("extra",new ListTag(10,children));
        return new TranslatableText.Text(new CompoundTag(list));
    }
}
