package calcite.world;

import calcite.command.StockCommandStorageSuggestions;
import calcite.runtime.StockDataCommands;
import calcite.runtime.StockExecuteCommand;
import calcite.wire.NbtCodec.*;
import calcite.wire.PlayCommandSuggestions;
import calcite.wire.PlayChatPresentation;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/** Actual saved lazy namespace owner, selected command operands and cold exact keys. */
public final class StockCommandStorageSuggestionsOwnerTest {
    private static void eq(Object actual,Object expected){if(!Objects.equals(actual,expected))throw new AssertionError(actual+" != "+expected);}
    private static void check(boolean valid,String reason){if(!valid)throw new AssertionError(reason);}
    private static CompoundTag v(int value){return new CompoundTag(Map.of("v",new IntTag(value)));}
    private static void seed(Path world,String namespace,Map<String,Tag> rows)throws IOException{
        var folder=Files.createDirectories(world.resolve("data").resolve(namespace));
        WorldTimeFiles.writeSavedData(WorldTimeFiles.Image.capture(folder.resolve("command_storage.dat")),
                new CompoundTag(Map.of("contents",new CompoundTag(rows))),ignored->{});
    }
    private static String key(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag list)tag=(CompoundTag)list.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static void run(StockDataCommands owner,String command)throws Exception{
        check(owner.execute(command,4,true).isPresent(),"actual storage command refused "+command);
    }
    private static PlayCommandSuggestions.Response suggest(StockDataCommands owner,String text)throws Exception{
        return StockCommandStorageSuggestions.suggestions(new PlayCommandSuggestions.Request(63,text),4,owner::completionKeys).orElseThrow();
    }
    private static String select(StockDataCommands owner,String text,String choice)throws Exception{
        var response=suggest(owner,text);check(response.suggestions().contains(choice),"missing known storage name "+choice+" in "+response);
        return text.substring(1,response.start())+choice+text.substring(response.start()+response.length());
    }
    private static List<byte[]> execute(StockDataCommands owner,String command)throws Exception{
        return StockExecuteCommand.execute(command,4,true,null,List.of(),null,null,owner,
                (nested,source,players)->owner.execute(nested,4,true,source,players)).orElseThrow();
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("stock-storage-key-hints");StockDataCommands closed;
        try{
            SavedWorldStartTest.setUp(root);
            seed(root,"fixture",Map.of("alpha",v(7),"beta_data",v(8),"empty",new CompoundTag(Map.of())));
            seed(root,"other",Map.of("branch/path",v(12)));seed(root,"untouched",Map.of("secret",v(77)));
            var cap=new LinkedHashMap<String,Tag>();for(int n=0;n<1003;n++)cap.put(String.format(java.util.Locale.ROOT,"id%04d",n),v(n));
            seed(root,"cap",cap);
            var bad=Files.createDirectories(root.resolve("data/bad")).resolve("command_storage.dat");Files.write(bad,new byte[]{1,2,3});
            Path fixture=root.resolve("data/fixture/command_storage.dat"),other=root.resolve("data/other/command_storage.dat"),untouched=root.resolve("data/untouched/command_storage.dat"),capped=root.resolve("data/cap/command_storage.dat");
            byte[] fixtureBefore=Files.readAllBytes(fixture),otherBefore=Files.readAllBytes(other),untouchedBefore=Files.readAllBytes(untouched),capBefore=Files.readAllBytes(capped);
            try(var save=SavedWorldStart.open(root)){
                var owner=new StockDataCommands(root);closed=owner;owner.bind(save);var actual=save.stockCommandStorage(root);var reader=save.commandStorageReader();
                // Physical files exist, but native keys knows only namespaces
                // already read or made. A suggestion never opens them.
                eq(suggest(owner,"/data get storage ").suggestions(),List.of());eq(owner.completionKeys(),List.of());
                check(Arrays.equals(fixtureBefore,Files.readAllBytes(fixture))&&Arrays.equals(otherBefore,Files.readAllBytes(other))&&
                        Arrays.equals(untouchedBefore,Files.readAllBytes(untouched))&&Arrays.equals(capBefore,Files.readAllBytes(capped)),"suggestion changed unseen files");
                run(owner,"data get storage fixture:alpha v");
                eq(suggest(owner,"/data get storage ").suggestions(),List.of("fixture:alpha","fixture:beta_data","fixture:empty"));
                eq(suggest(owner,"/data get storage data").suggestions(),List.of("fixture:beta_data"));
                check(owner.completionKeys()==owner.completionKeys(),"stable immutable key list not reused");
                run(owner,"data get storage ghost:box");check(!Files.exists(root.resolve("data/ghost")),"missing lookup wrote namespace");
                eq(owner.completionKeys(),List.of("fixture:alpha","fixture:beta_data","fixture:empty"));
                String chosen=select(owner,"/data modify storage fixture:al","fixture:alpha");
                run(owner,chosen+" v set value 9");eq(actual.read("fixture","alpha"),v(9));
                // Native path ownership starts an already held stamp before
                // durable staging. Observing keys at begin must not retain the
                // removed key when the same numeric stamp commits the new image.
                var cut=actual.beginChange("fixture","beta_data");long stamp=reader.namespaceStamp("fixture","alpha");Object before=reader.namespaceVersion("fixture","alpha");
                eq(suggest(owner,"/data get storage beta").suggestions(),List.of("fixture:beta_data"));
                actual.finishChange(cut,new CompoundTag(Map.of()),1,false);
                eq(reader.namespaceStamp("fixture","alpha"),stamp);check(before!=reader.namespaceVersion("fixture","alpha"),"same native stamp kept stale immutable image");
                eq(suggest(owner,"/data get storage beta").suggestions(),List.of());
                // The unseen source namespace must not be discovered by a
                // from-storage suggestion or by an unrelated target read.
                String source="/data modify storage fixture:alpha copied set from storage oth";
                eq(suggest(owner,source).suggestions(),List.of());
                run(owner,"data get storage other:branch/path v");
                run(owner,select(owner,source,"other:branch/path")+" v");
                eq(actual.read("fixture","alpha"),new CompoundTag(Map.of("v",new IntTag(9),"copied",new IntTag(12))));
                run(owner,"data modify storage another:new v set value 3");eq(suggest(owner,"/data get storage another:").suggestions(),List.of("another:new"));
                String condition=select(owner,"/execute if data storage fixture:al","fixture:alpha")+" v";
                eq(key(execute(owner,condition).getFirst()),"commands.execute.conditional.pass_count");
                String store=select(owner,"/execute store result storage another:n","another:new")+" stored int 1 run data get storage fixture:alpha v";
                eq(key(execute(owner,store).getFirst()),"commands.data.storage.query");
                eq(actual.read("another","new"),new CompoundTag(Map.of("v",new IntTag(3),"stored",new IntTag(9))));
                String macro=select(owner,"/function fixture:macro with storage fixture:al","fixture:alpha");
                String id=macro.substring("function fixture:macro with storage ".length());
                eq(owner.functionArguments("storage "+id,null,null,List.of()).orElseThrow(),actual.read("fixture","alpha"));
                eq(suggest(owner,"/data get storage untouched:").suggestions(),List.of());
                // The same read-only owner that selected loot sees also
                // counts as a namespace read, with no write or scanning.
                reader.namespaceVersion("untouched","secret");eq(suggest(owner,"/data get storage untouched:").suggestions(),List.of("untouched:secret"));
                check(Arrays.equals(untouchedBefore,Files.readAllBytes(untouched)),"lens key read changed namespace");
                eq(suggest(owner,"/data get storage cap:").suggestions(),List.of());
                run(owner,"data get storage cap:id0000 v");
                var capNames=suggest(owner,"/data get storage cap:").suggestions();
                eq(capNames,cap.keySet().stream().limit(1000).map(n->"cap:"+n).toList());check(Arrays.equals(capBefore,Files.readAllBytes(capped)),"capped query wrote namespace");
                var stableNames=owner.completionKeys();for(int i=0;i<32;i++)check(owner.completionKeys()==stableNames,"large immutable key cache rebuilt without any change");
                var priorKeys=owner.completionKeys();
                try{run(owner,"data get storage bad:one");throw new AssertionError("bad file accepted");}catch(IOException refused){}
                eq(owner.completionKeys(),priorKeys);eq(Files.readAllBytes(bad).length,3);
                var foreign=new AtomicBoolean();Thread thread=Thread.ofPlatform().start(()->{
                    try{owner.completionKeys();}catch(IOException refused){foreign.set(true);}
                });thread.join();check(foreign.get(),"key cache bypassed world/thread ownership");
                // Real external valid image drift doesn't gain key visibility
                // in this existing cached owner or authorize a stale write.
                var payload=new LinkedHashMap<String,Tag>();payload.put("alpha",actual.read("fixture","alpha"));
                payload.put("empty",new CompoundTag(Map.of()));payload.put("intruder",v(99));
                seed(root,"fixture",payload);var external=Files.readAllBytes(fixture);
                eq(suggest(owner,"/data get storage intruder").suggestions(),List.of());
                try{run(owner,"data merge storage fixture:alpha {stale:1}");throw new AssertionError("stale set accepted");}catch(IOException refused){}
                eq(suggest(owner,"/data get storage intruder").suggestions(),List.of());
                check(Arrays.equals(external,Files.readAllBytes(fixture)),"stale suggestion/write changed foreign image");
            }
            try{closed.completionKeys();throw new AssertionError("closed key cache accepted");}
            catch(IllegalStateException refused){eq(refused.getMessage(),"saved world lease is closed");}
            try(var save=SavedWorldStart.open(root)){
                var owner=new StockDataCommands(root);owner.bind(save);
                eq(suggest(owner,"/data get storage ").suggestions(),List.of());
                run(owner,"data get storage fixture:alpha v");
                eq(suggest(owner,"/data get storage ").suggestions(),List.of("fixture:alpha","fixture:empty","fixture:intruder"));
                eq(save.stockCommandStorage(root).read("fixture","alpha"),new CompoundTag(Map.of("v",new IntTag(9),"copied",new IntTag(12))));
                run(owner,"data get storage another:new stored");
                eq(save.stockCommandStorage(root).read("another","new"),new CompoundTag(Map.of("v",new IntTag(3),"stored",new IntTag(9))));
            }
        }finally{try(var walk=Files.walk(root)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
        System.out.println("native lazy storage names: actual selected read/write/copy/count/store/macro, same-stamp key refresh, 1003 physical keys/1000 cap, foreign/stale/closed and cold namespace reset");
    }
}
