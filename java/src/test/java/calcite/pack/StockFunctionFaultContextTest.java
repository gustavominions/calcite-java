package calcite.pack;

import calcite.registry.RegistryTags;
import calcite.runtime.StockFunctionCommands;
import calcite.runtime.TickWatchdog;
import calcite.world.SavedScheduledFunctions;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

public final class StockFunctionFaultContextTest {
    private static void check(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static String hash(String s)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes(s)));}
    public static void main(String[] args)throws Exception {
        String prefix="test:"+ "very_long_function_name_".repeat(5);
        String previous=prefix+"before",next=prefix+"after",outer="test:outer";
        String oldText="say previous\n",newText="say first\nsay error\n";
        var tags=RegistryTags.merge(List.of());
        var old=ServerFunctions.read(Map.of(outer,bytes("function "+next+"\n"),previous,bytes(oldText)),tags);
        var current=ServerFunctions.read(Map.of(outer,bytes("function "+next+"\n"),next,bytes(newText)),tags);
        var commands=new StockFunctionCommands();
        var failure=new IOException("fixture storage refusal");
        var innerSite=new StockFunctionCommands.FunctionSite(next,hash(newText),2);
        var outerSite=new StockFunctionCommands.FunctionSite(outer,hash("function "+next+"\n"),1);
        var expected=List.of(innerSite,outerSite);
        var reported=new AtomicReference<List<StockFunctionCommands.FunctionSite>>();
        var sampled=new CountDownLatch(1);
        // Simulated crash at the actual command dispatcher boundary. The outer invocation
        // retained its old catalog while the nested invocation resolved the newer one.
        try(var watchdog=new TickWatchdog(Duration.ofMillis(35),Thread.currentThread(),hang->{
            reported.set(commands.activeFunctions());sampled.countDown();
        })){
            StockFunctionCommands.Dispatcher inner=(line,permission)->{
                if(line.equals("say error")){
                    watchdog.next(System.nanoTime(),1);
                    try{check(sampled.await(2,TimeUnit.SECONDS),"watchdog sampled owner");}
                    catch(InterruptedException ex){Thread.currentThread().interrupt();throw new IOException(ex);}
                    throw failure;
                }
                return Optional.of(List.of());
            };
            try {
                commands.scheduled(new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION,outer),old,
                        (line,permission)->commands.execute(line,permission,false,Optional.of(current),inner));
                throw new AssertionError("failure swallowed");
            } catch(IOException received) {
                check(received==failure,"original owner outcome preserved");
                var trace=StockFunctionCommands.trace(received).orElseThrow();
                check(trace.sites().equals(expected),"exact innermost and outer identity "+trace.sites());
                check(StockFunctionCommands.trace(new IOException("outer wrapper",received)).orElseThrow()==trace,"chain retains marker");
            }
        }
        check(expected.equals(reported.get()),"watchdog received same full source identity");
        check(commands.activeFunctions().isEmpty(),"failed nested invocation exits cleanly");
        commands.execute("function "+previous,2,false,Optional.of(old),(line,p)->Optional.empty());
        check(commands.activeFunctions().isEmpty(),"ordinary unsupported line is not retained");
        commands.execute("function "+next,2,false,Optional.of(current),(line,p)->Optional.of(List.of()));
        check(commands.activeFunctions().isEmpty(),"future invocation healthy");
        check(old.resolve(previous).orElseThrow().getFirst().sourceSha256().equals(hash(oldText)),"old catalog untouched");
        System.out.println("function provenance: exact long ID/source hashes, deepest nested failure, real watchdog, same-size catalog replacement, normal/failed unwinding");
    }
}
