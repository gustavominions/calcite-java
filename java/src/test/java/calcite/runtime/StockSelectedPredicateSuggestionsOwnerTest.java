package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.StockCommandTree;
import calcite.command.StockSelectedPredicateSuggestions;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.pack.ServerDataPacks;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.function.Supplier;

/** Native named predicate argument syntax and completion on the real selected pack owner. */
public final class StockSelectedPredicateSuggestionsOwnerTest {
    private static final String FIVE="{\"type\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:storage\",\"storage\":\"lent:box\",\"path\":\"v\"},\"test\":5}";
    private static final String META="{\"pack\":{\"description\":\"selected predicate suggestions\",\"min_format\":[129,0],\"max_format\":[129,0]}}";
    private static final PreparedCohortService.Player SOURCE=source();
    private static PreparedCohortService.Player source(){
        var pos=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Peer",1,"minecraft:overworld",motion);
    }
    private static void eq(Object got,Object wanted){if(!Objects.equals(got,wanted))throw new AssertionError("values differ: "+got+" != "+wanted);}
    private static void put(Path root,String name,String text)throws IOException{
        var file=root.resolve(name);Files.createDirectories(file.getParent());Files.writeString(file,text);
    }
    private static String reference(String id){return "{\"condition\":\"minecraft:reference\",\"name\":\""+id+"\"}";}
    private static int literal(CommandTreePacket.Tree tree,int parent,String name){
        return tree.nodes().get(parent).children().stream().filter(i->tree.nodes().get(i).kind().equals(new CommandTreePacket.Literal(name))).findFirst().orElse(-1);
    }
    private static void tree()throws Exception{
        for(int permission:new int[]{0,1})eq(literal(StockCommandTree.player(permission),0,"execute"),-1);
        for(int permission:new int[]{2,3,4}){
            byte[] packet=CommandTreePacket.write(StockCommandTree.player(permission));
            var tree=CommandTreePacket.read(packet);eq(Arrays.equals(packet,CommandTreePacket.write(tree)),true);
            int execute=literal(tree,tree.root(),"execute");
            for(String name:List.of("if","unless")){
                int condition=literal(tree,execute,name),pred=literal(tree,condition,"predicate");
                if(pred<0)throw new AssertionError(name);
                var node=tree.nodes().get(pred);eq(node.children().size(),1);eq(node.executable(),false);
                var arg=tree.nodes().get(node.children().getFirst());
                var kind=(CommandTreePacket.Argument)arg.kind();
                eq(kind.name(),"predicate");eq(kind.parser(),31);eq(HexFormat.of().formatHex(kind.properties()),"03");
                eq(kind.suggestion(),Optional.empty());eq(arg.executable(),true);eq(arg.restricted(),false);
                eq(arg.redirect(),OptionalInt.of(execute));eq(arg.children(),List.of());
            }
        }
    }
    private static void check(String input,Supplier<List<String>> names,String... expected)throws Exception{
        var req=new PlayCommandSuggestions.Request(19,input);var want=List.of(expected);
        for(int permission:new int[]{2,3,4}){
            var result=StockSelectedPredicateSuggestions.suggestions(req,permission,names).orElseThrow(()->new AssertionError(input));
            eq(result.suggestions(),want);
            int start=want.isEmpty()?0:input.lastIndexOf(' ')+1,length=want.isEmpty()?0:input.length()-start;
            eq(result.start(),start);eq(result.length(),length);eq(result.id(),19);
            var wire=new PacketReader(result.encode());
            eq(wire.varInt(),PlayCommandSuggestions.RESPONSE);eq(wire.varInt(),19);eq(wire.varInt(),start);
            eq(wire.varInt(),length);eq(wire.varInt(),want.size());
            for(String value:want){eq(wire.string(32767),value);eq(wire.bool(),false);}
            wire.finish();
        }
    }
    private static PreparedCohortService.TicketedWorld open(SavedWorldStart save,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        save.registry(registry);
        return LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save);
    }
    private static String key(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag e)tag=(CompoundTag)e.elements().getFirst();
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static void configurePacks(Path root)throws Exception{
        var old=LevelDatFile.readCurrent(root);
        LevelDatFile.saveCurrent(root,new LevelData(old.name(),old.gameType(),old.difficulty(),old.allowCommands(),old.time(),
                old.spawn(),old.initialized(),old.brands(),old.modded(),old.removedFeatures(),old.versionHistory(),old.player(),
                Optional.of(new LevelData.DataPacks(List.of("vanilla","file/lent"),List.of("file/off"))),old.features()),System.currentTimeMillis());
    }
    public static void main(String[] args)throws Exception{
        tree();
        for(int permission:new int[]{0,1,5})
            eq(StockSelectedPredicateSuggestions.suggestions(new PlayCommandSuggestions.Request(1,"/execute if predicate "),permission,
                    ()->{throw new AssertionError("permission consulted catalogue");}).isPresent(),false);
        for(String input:List.of("/execute anchored feet","/say predicate test","/execute run say predicate foo","/execute if predicate"))
            eq(StockSelectedPredicateSuggestions.suggestions(new PlayCommandSuggestions.Request(1,input),2,
                    ()->{throw new AssertionError("unrelated consulted catalogue "+input);}).isPresent(),false);
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-selected-predicate-suggestions");
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            var pack=root.resolve("datapacks/lent");put(pack,"pack.mcmeta",META);
            put(pack,"data/lent/predicate/five.json",FIVE);
            put(pack,"data/lent/predicate/five_ref.json",reference("lent:five"));
            put(pack,"data/minecraft/predicate/ref_five.json",reference("lent:five"));
            put(pack,"data/custom/predicate/foo/bar_baz.json","{\"condition\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:score\",\"target\":{\"type\":\"minecraft:fixed\",\"name\":\"#n\"},\"score\":\"five\"},\"test\":0}");
            put(pack,"data/lent/predicate/damaged.json",FIVE.replace("lent:box","damaged:box"));
            put(pack,"data/lent/predicate/open.json",FIVE.replace("lent:box","damaged:box").replace("\"test\":5","\"test\":{}"));
            put(pack,"data/lent/predicate/chance.json","{\"condition\":\"minecraft:random_chance\",\"chance\":1}");
            put(pack,"data/lent/predicate/cycle.json",reference("lent:cycle"));
            put(pack,"data/lent/predicate/missing.json",reference("lent:absent"));
            put(pack,"data/lent/predicate/malformed.json","{oops");
            put(pack,"data/lent/predicate/context.json","{\"condition\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:score\",\"target\":{\"type\":\"minecraft:context\",\"target\":\"this\"},\"score\":\"five\"},\"test\":0}");
            var off=root.resolve("datapacks/off");put(off,"pack.mcmeta",META);put(off,"data/off/predicate/five.json",FIVE);
            configurePacks(root);
            Path damaged=root.resolve("data/damaged/command_storage.dat");Files.createDirectories(damaged.getParent());Files.write(damaged,new byte[]{1,2,3});
            Path logs=Files.createDirectory(temp.resolve("rescue")),file=root.resolve("data/lent/command_storage.dat");
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var owner=open(save,assets,registry)){
                eq(save.dataPacks().enabled().contains("file/lent"),true);eq(save.dataPacks().enabled().contains("file/off"),false);
                var loot=owner.blockLoot().orElseThrow();
                Supplier<List<String>> names=loot::selectedLensPredicateNames;
                var admitted=names.get();
                eq(admitted,List.of("custom:foo/bar_baz","lent:damaged","lent:five","lent:five_ref","lent:open","minecraft:ref_five"));
                eq(admitted==names.get(),true);
                check("/execute if predicate ",names,admitted.toArray(String[]::new));
                check("execute unless predicate F",names,"custom:foo/bar_baz","lent:five","lent:five_ref","minecraft:ref_five");
                check("/execute if predicate lent:f",names,"lent:five","lent:five_ref");
                check("/execute if predicate lent:five",names,"lent:five_ref");
                check("/execute if predicate lent:five_ref",names);
                check("/execute unless predicate ref",names,"lent:five_ref","minecraft:ref_five");
                check("/execute positioned 1 2 3 if predicate baz",names,"custom:foo/bar_baz");
                check("/execute if predicate lent:five run execute unless predicate cu",names,"custom:foo/bar_baz");
                check("/execute if predicate lent:five unless predicate lent:o",names,"lent:open");
                check("/execute as \"あ\" if predicate le",names,"lent:damaged","lent:five","lent:five_ref","lent:open");
                check("/execute if predicate off:",names);
                check("/execute if predicate lent:chance",names);
                for(String invalid:List.of("/execute if predicate #lent:five","/execute if predicate {condition:\"minecraft:reference\"}",
                        "/execute if predicate lent:missing run execute if predicate lent:", "/execute facing entity @s eyes if predicate ",
                        "/execute if predicate lent:five run say predicate foo", "/execute if predicate :ref_five run execute if predicate lent:"))
                    eq(StockSelectedPredicateSuggestions.suggestions(new PlayCommandSuggestions.Request(1,invalid),2,names).isPresent(),false);
                eq(Files.exists(file),false);
                eq(Arrays.equals(new byte[]{1,2,3},Files.readAllBytes(damaged)),true);
                // The exact selected suggestion reaches the existing
                // authorized operator dispatcher and physical storage.
                var storage=new StockDataCommands(root);storage.bind(save);
                save.rescueTick(1);
                eq(key(storage.execute("data modify storage lent:box v set value 5",2,true).orElseThrow().getFirst()),"commands.data.storage.modified");
                String input="/execute if predicate lent:f";
                var complete=StockSelectedPredicateSuggestions.suggestions(new PlayCommandSuggestions.Request(2,input),2,names).orElseThrow();
                String command=input.substring(1,complete.start())+"lent:five"+input.substring(complete.start()+complete.length());
                command+=" run data modify storage lent:other seen set value 1";
                save.rescueTick(2);
                var reply=StockExecuteCommand.execute(command,2,true,SOURCE,List.of(SOURCE),owner,null,storage,
                        (nested,who,players)->storage.execute(nested,2,true,who,players)).orElseThrow();
                eq(reply.size(),1);eq(key(reply.getFirst()),"commands.data.storage.modified");
                eq(save.commandStorageReader().read("lent","other").children().get("seen"),new IntTag(1));
                for(String invalid:List.of("off:five","lent:chance","lent:cycle","lent:damaged"))
                    eq(StockExecuteCommand.execute("execute unless predicate "+invalid,2,true,SOURCE,List.of(SOURCE),owner,null,storage,
                            (nested,who,players)->{throw new AssertionError("unsupported dispatch");}).isPresent(),false);
                StockStorageLootJournalWitness.verify(logs,file,2);
                // Captured resources stay immutable, even before a cold
                // replacement. Suggestion evaluation does not reopen files.
                put(pack,"data/lent/predicate/five.json",FIVE.replace("\"test\":5","\"test\":6"));
                eq(names.get(),admitted);
                var pass=StockExecuteCommand.execute("execute if predicate lent:five",2,true,SOURCE,List.of(SOURCE),owner,null,storage,
                        (nested,who,players)->{throw new AssertionError("unexpected dispatch");}).orElseThrow();
                eq(key(pass.getFirst()),"commands.execute.conditional.pass");
                put(pack,"data/lent/predicate/five.json",FIVE);
                // Separate actual captured pack large enough for native
                // response cap. No store/score read is permitted by its
                // supplied read-only lens during the catalogue pass.
                Path bulk=temp.resolve("bulk"),bp=bulk.resolve("datapacks/bulk");put(bp,"pack.mcmeta",META);
                put(bp,"data/bulk/predicate/base.json",FIVE);
                for(int i=0;i<1002;i++)put(bp,"data/bulk/predicate/p%04d.json".formatted(i),reference("bulk:base"));
                var selected=ServerDataPacks.open(bulk,Optional.empty(),LevelData.VANILLA_FEATURES);
                eq(selected.selectedPredicateNames(1000,8L<<20).isEmpty(),true);
                var large=loot.withSelectedStorageBlockLoot(selected,(ns,path)->{throw new AssertionError("catalogue read storage");},
                        (holder,objective)->{throw new AssertionError("catalogue read score");});
                eq(large.selectedLensPredicateNames().size(),1003);
                var cap=StockSelectedPredicateSuggestions.suggestions(new PlayCommandSuggestions.Request(3,"/execute if predicate bulk:p"),2,
                        large::selectedLensPredicateNames).orElseThrow();
                eq(cap.suggestions().size(),1000);eq(cap.suggestions().getFirst(),"bulk:p0000");eq(cap.suggestions().getLast(),"bulk:p0999");
                // An otherwise small selected pack can share a larger
                // reference across many names. The aggregate catalogue
                // budget must fail closed, without changing the already
                // admitted direct named predicate compiler.
                put(bp,"data/bulk/predicate/base.json",FIVE+" ".repeat(32768));
                var repeated=ServerDataPacks.open(bulk,Optional.empty(),LevelData.VANILLA_FEATURES);
                eq(repeated.selectedPredicateNames(4096,1).isEmpty(),true);
                var bounded=loot.withSelectedStorageBlockLoot(repeated,(ns,path)->{throw new AssertionError("budget read storage");});
                eq(bounded.selectedLensPredicateNames(),List.of());
                eq(bounded.selectedLensPredicate("bulk:p0000")!=null,true);
                eq(large.selectedLensPredicateNames().size(),1003); // original captured owner
            }
            byte[] finalBytes=Files.readAllBytes(file);
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);var owner=open(save,assets,registry)){
                eq(Arrays.equals(finalBytes,Files.readAllBytes(file)),true);
                eq(save.commandStorageReader().read("lent","other").children().get("seen"),new IntTag(1));
                check("/execute if predicate lent:f",owner.blockLoot().orElseThrow()::selectedLensPredicateNames,"lent:five","lent:five_ref");
            }
            System.out.println("tree op2-4 exact native predicate parser/context/redirection; 39 name response bodies across permissions/cold, 1000-cap from 1003 real selected definitions, selected physical execute feedback +2 exact storage journal records");
        }finally{try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
