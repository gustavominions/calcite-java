package calcite.pack;

import calcite.pack.PackResourceStacks.Id;
import calcite.registry.RegistryTags;
import calcite.runtime.StockFunctionCommands;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.ListTag;
import calcite.wire.PlayChatPresentation;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.SavedScheduledFunctions;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class ServerFunctionsTest {
    public static void main(String[] args) throws Exception {
        completionBounds();
        directReturns();
        returningFunctions();
        var tag = new Id("test", "group");
        var tags = RegistryTags.merge(List.of(new RegistryTags.Fragment(tag, new RegistryTags.Declaration(List.of(
                new RegistryTags.Entry(new Id("test", "first"), false, true),
                new RegistryTags.Entry(new Id("test", "missing"), false, false),
                new RegistryTags.Entry(new Id("test", "macro"), false, true)), false))));
        var catalog = ServerFunctions.read(Map.of(
                "test:first", bytes("# comment\r\nsay hello \\\r\nworld\n"),
                "test:macro", bytes("$say $(who) $(n)\n"),
                "test:bad", bytes("/say invalid\n"),
                "test:loop", bytes("function test:loop\n")), tags);
        var group = catalog.resolve("#test:group").orElseThrow();
        assert group.size() == 2;
        assert group.getFirst().instantiate(Optional.empty()).equals(List.of("say hello world"));
        assert group.getLast().instantiate(Optional.of(new CompoundTag(Map.of(
                "who", new StringTag("Alex"), "n", new IntTag(3))))).equals(List.of("say Alex 3"));
        assert catalog.resolve("test:bad").isEmpty();
        try {
            group.getLast().instantiate(Optional.empty());
            throw new AssertionError("macro accepted missing arguments");
        } catch (IllegalArgumentException expected) {}
        var commands = new StockFunctionCommands();
        var seen = new ArrayList<String>();
        commands.execute("function test:first", 4, false, Optional.of(catalog), (line, level) -> {
            assert level == 2;
            seen.add(line);
            return Optional.of(List.of());
        }).orElseThrow();
        assert seen.equals(List.of("say hello world"));
        seen.clear();
        commands.execute("function test:macro with storage test:args nested", 2, false, Optional.of(catalog),
                (line, level) -> { seen.add(line); return Optional.of(List.of()); },
                (target, path) -> {
                    assert target.equals("storage test:args") && path.equals("nested");
                    return Optional.of(new CompoundTag(Map.of("who", new StringTag("Steve"), "n", new IntTag(7))));
                }).orElseThrow();
        assert seen.equals(List.of("say Steve 7"));
        var queue=SavedScheduledFunctions.load(Optional.empty());
        commands.schedule("schedule function test:first 2t",2,false,Optional.of(catalog),Optional.of(queue),100).orElseThrow();
        commands.schedule("schedule function test:first 3t append",2,false,Optional.of(catalog),Optional.of(queue),100).orElseThrow();
        var restored=SavedScheduledFunctions.load(Optional.of(queue.packed()));
        var due=new ArrayList<SavedScheduledFunctions.Callback>();
        restored.runDue(102,due::add);
        assert due.size()==1 && due.getFirst().id().equals("test:first");
        commands.schedule("schedule clear test:first",2,false,Optional.of(catalog),Optional.of(queue),100).orElseThrow();
        assert queue.ids().isEmpty();
        seen.clear();
        commands.scheduled(new SavedScheduledFunctions.Callback(SavedScheduledFunctions.Kind.FUNCTION_TAG,"test:group"),
                catalog,(line,level)->{seen.add(line);return Optional.of(List.of());});
        assert seen.equals(List.of("say hello world")); // a macro needs arguments
        assert commands.execute("function test:first", 1, false, Optional.of(catalog),
                (line, level) -> { throw new AssertionError(); }).isEmpty();
        class Recursion {
            int calls;
            Optional<List<byte[]>> run(String line, int level) throws java.io.IOException {
                calls++;
                return commands.execute(line, level, false, Optional.of(catalog), this::run);
            }
        }
        var recursive = new Recursion();
        recursive.run("function test:loop", 2);
        assert recursive.calls <= 65;
    }
    private static void completionBounds() {
        var fragments=new ArrayList<RegistryTags.Fragment>();
        var member=new Id("fixture","one");
        for(int i=0;i<140;i++){
            var name=new Id("fixture","depth"+i);
            var entry=i==139?new RegistryTags.Entry(member,false,true):
                    new RegistryTags.Entry(new Id("fixture","depth"+(i+1)),true,false);
            fragments.add(new RegistryTags.Fragment(name,new RegistryTags.Declaration(List.of(entry),false)));
        }
        var cycle=new Id("fixture","cycle");
        fragments.add(new RegistryTags.Fragment(cycle,new RegistryTags.Declaration(
                List.of(new RegistryTags.Entry(cycle,true,false)),false)));
        var missing=new Id("fixture","missing");
        fragments.add(new RegistryTags.Fragment(missing,new RegistryTags.Declaration(
                List.of(new RegistryTags.Entry(new Id("fixture","absent"),false,true)),false)));
        var catalog=ServerFunctions.read(Map.of("fixture:one",bytes("say one")),
                RegistryTags.merge(fragments));
        var got=catalog.completionNames();
        assert !got.contains("#fixture:depth0");
        assert got.contains("#fixture:depth139")&&got.contains("#fixture:cycle");
        assert !got.contains("#fixture:missing")&&got.contains("fixture:one");
        assert catalog.resolve("#fixture:cycle").orElseThrow().isEmpty();
    }
    private static void directReturns() throws Exception {
        var ids=List.of("minus","fail","fall","opaque");
        var members=ids.stream().map(id->new RegistryTags.Entry(new Id("test",id),false,true)).toList();
        var tags=RegistryTags.merge(List.of(new RegistryTags.Fragment(new Id("test","returns"),
                new RegistryTags.Declaration(members,false))));
        var catalog=Optional.of(ServerFunctions.read(Map.of("test:minus",bytes("return  -2147483648\nsay never"),
                "test:fail",bytes("return fail\nsay never"),"test:fall",bytes("say fall"),
                "test:opaque",bytes("return run say nested\nsay never")),tags));
        var calls=new ArrayList<String>();
        StockFunctionCommands.Dispatcher dispatch=(line,level)->{
            assert level==2;
            calls.add(line);
            return Optional.of(List.of());
        };
        var commands=new StockFunctionCommands();
        var packets=commands.execute("function #test:returns",4,true,catalog,dispatch).orElseThrow();
        assert calls.equals(List.of("say fall","say nested"));
        assert packets.size()==3;
        var header=message(packets.getFirst(),"commands.function.scheduled.multiple");
        var names=(CompoundTag)((ListTag)header.children().get("with")).elements().getFirst();
        var extra=((ListTag)names.children().get("extra")).elements();
        assert extra.size()==7;
        for(int i=0;i<ids.size();i++) {
            assert ((CompoundTag)extra.get(i*2)).children().get("").equals(new StringTag("test:"+ids.get(i)));
            if(i>0)assert ((CompoundTag)extra.get(i*2-1)).children().equals(
                    Map.of("text",new StringTag(", "),"color",new StringTag("gray")));
        }
        for(int i=0;i<2;i++) {
            var result=message(packets.get(i+1),"commands.function.result");
            var args=((ListTag)result.children().get("with")).elements();
            assert ((CompoundTag)args.getFirst()).children().get("").equals(new StringTag("test:"+ids.get(i)));
            assert ((CompoundTag)args.get(1)).children().get("").equals(new IntTag(i==0?Integer.MIN_VALUE:0));
        }
        calls.clear();
        assert commands.execute("function #test:returns",2,false,catalog,dispatch).orElseThrow().isEmpty();
        assert calls.equals(List.of("say fall","say nested"));
    }
    private static void returningFunctions() throws Exception {
        var tags=RegistryTags.merge(List.of(
                tag("returning","fall","value","never"),
                tag("all_fall","fall","never"),
                tag("returning_fail","fail","never")));
        var catalog=Optional.of(ServerFunctions.read(Map.of(
                "test:start",bytes("return run function #test:returning\nsay never"),
                "test:start_fall",bytes("return run function #test:all_fall\nsay never"),
                "test:start_fail",bytes("return run function #test:returning_fail\nsay never"),
                "test:start_macro",bytes("return run function test:macro with storage test:arguments value\nsay never"),
                "test:start_missing",bytes("return run function test:missing\nsay never"),
                "test:fall",bytes("say first"),
                "test:value",bytes("return 8"),
                "test:fail",bytes("return fail"),
                "test:never",bytes("say later"),
                "test:macro",bytes("$return $(count)")),tags));
        var calls=new ArrayList<String>();
        var commands=new StockFunctionCommands();
        StockFunctionCommands.Dispatcher dispatch=(line,level)->{
            assert level==2;
            calls.add(line);
            return Optional.of(List.of());
        };
        for(var row:List.of("start","start_fall","start_fail","start_macro","start_missing")) {
            calls.clear();
            var packets=commands.execute("function test:"+row,4,true,catalog,dispatch,(target,path)->{
                assert target.equals("storage test:arguments")&&path.equals("value");
                return Optional.of(new CompoundTag(Map.of("count",new IntTag(19))));
            }).orElseThrow();
            assert calls.equals(switch(row) {
                case "start" -> List.of("say first");
                case "start_fall" -> List.of("say first","say later");
                default -> List.of();
            }) : row+": "+calls;
            message(packets.getFirst(),"commands.function.scheduled.single");
            if(row.equals("start_missing")) {
                assert packets.size()==1;
                continue;
            }
            assert packets.size()==2;
            var result=message(packets.getLast(),"commands.function.result");
            var args=((ListTag)result.children().get("with")).elements();
            assert ((CompoundTag)args.getFirst()).children().get("").equals(new StringTag("test:"+row));
            assert ((CompoundTag)args.getLast()).children().get("").equals(new IntTag(switch(row) {
                case "start" -> 8;
                case "start_macro" -> 19;
                default -> 0;
            }));
        }
    }
    private static RegistryTags.Fragment tag(String id,String... members) {
        return new RegistryTags.Fragment(new Id("test",id),new RegistryTags.Declaration(
                java.util.Arrays.stream(members).map(member->new RegistryTags.Entry(new Id("test",member),false,true))
                        .toList(),false));
    }
    private static CompoundTag message(byte[] packet,String key)throws Exception {
        var msg=PlayChatPresentation.decodeSystem(packet);
        assert !msg.overlay();
        var root=(CompoundTag)msg.content();
        assert root.children().get("translate").equals(new StringTag(key));
        return root;
    }
    private static byte[] bytes(String text) { return text.getBytes(StandardCharsets.UTF_8); }
}
