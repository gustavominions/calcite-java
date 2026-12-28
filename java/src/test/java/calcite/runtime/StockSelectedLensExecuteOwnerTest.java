package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.PinnedVanillaRegistrySnapshot;
import calcite.wire.PlayChatPresentation;
import calcite.wire.ScalarItemStacks;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class StockSelectedLensExecuteOwnerTest {
    private static final String PASS="commands.execute.conditional.pass",FAIL="commands.execute.conditional.fail";
    private static final String FIVE="{\"type\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:storage\",\"storage\":\"lent:box\",\"path\":\"v\"},\"test\":5}";
    private static final PreparedCohortService.Player A=peer(1),B=peer(2);
    private static final List<PreparedCohortService.Player> PEERS=List.of(B,A);
    private static PreparedCohortService.Player peer(int n){
        var pos=new Vec3(n,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,n),"Peer"+n,n,"minecraft:overworld",motion)
                .withSelectorOrder(n,n);
    }
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static void put(Path pack,String name,String text)throws IOException{
        var p=pack.resolve(name);Files.createDirectories(p.getParent());Files.writeString(p,text);
    }
    private static String reference(String name){return "{\"condition\":\"minecraft:reference\",\"name\":\""+name+"\"}";}
    private static CompoundTag feedback(byte[] packet)throws Exception{
        var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packet).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return tag;
    }
    private static String key(byte[] packet)throws Exception{
        var tag=feedback(packet);
        // The native predicate test is a boolean condition, not numeric.
        if(tag.children().containsKey("with"))throw new AssertionError("unexpected condition count");
        return ((StringTag)tag.children().get("translate")).value();
    }
    private static final PreparedCohortService.CommandAccess BOARD_ACCESS=new PreparedCohortService.CommandAccess(){
        @Override public boolean give(List<UUID> ids,ScalarItemStacks.Stack stack,int count){throw new AssertionError("unexpected give");}
        @Override public void broadcast(List<byte[]> packets){}
    };
    private static final class Runner {
        final PreparedCohortService.TicketedWorld world;
        final StockDataCommands storage;
        final StockScoreboardCommands board;
        final StockFunctionCommands functions=new StockFunctionCommands();
        final List<String> calls=new ArrayList<>();
        Runner(PreparedCohortService.TicketedWorld world,SavedWorldStart save,Path root)throws IOException{
            this.world=world;storage=new StockDataCommands(root);storage.bind(save);board=StockScoreboardCommands.open(save);
        }
        Optional<List<byte[]>> exec(String command,int permission,boolean feedback,PreparedCohortService.Player source)throws IOException{
            return StockExecuteCommand.execute(command,permission,feedback,source,PEERS,world,null,storage,board,
                    (nested,who,players)->{
                        calls.add((who==null?"console":who.name())+" "+permission+" "+nested);
                        return dispatch(nested,permission,feedback,who);
                    });
        }
        Optional<List<byte[]>> dispatch(String command,int permission,boolean feedback,PreparedCohortService.Player source)throws IOException{
            var function=functions.execute(command,permission,feedback,world.functions(),
                    (nested,level)->dispatch(nested,level,false,source));
            if(function.isPresent())return function;
            var execute=exec(command,permission,feedback,source);
            if(execute.isPresent())return execute;
            var data=storage.execute(command,permission,feedback,source,PEERS);
            if(data.isPresent())return data;
            return board.execute(command,permission,feedback,source,PEERS,BOARD_ACCESS);
        }
        void test(String command,boolean pass,PreparedCohortService.Player source)throws Exception{
            var packets=exec(command,2,true,source).orElseThrow(()->new AssertionError(command));
            eq(packets.size(),1);eq(key(packets.getFirst()),pass?PASS:FAIL);
        }
        void mutate(String command)throws Exception{
            var packets=dispatch(command,2,true,A).orElseThrow(()->new AssertionError(command));
            eq(packets.size(),1);
        }
    }
    private static PreparedCohortService.TicketedWorld open(SavedWorldStart save,Path assets,PinnedVanillaRegistrySnapshot registry)throws Exception{
        save.registry(registry);
        return LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save);
    }
    public static void main(String[] args)throws Exception{
        String configured=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(configured==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        Path assets=Path.of(configured);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var temp=Files.createTempDirectory("stock-named-lens-execute");
        try{
            Path root=temp.resolve("world");StockWorldInitializer.createFlat(root,assets,42);
            Path pack=root.resolve("datapacks/lent"),logs=Files.createDirectory(temp.resolve("rescue"));
            put(pack,"pack.mcmeta","{\"pack\":{\"description\":\"named lens source\",\"min_format\":[129,0],\"max_format\":[129,0]}}");
            put(pack,"data/lent/predicate/five.json",FIVE);
            put(pack,"data/minecraft/predicate/ref_five.json",reference("lent:five"));
            put(pack,"data/lent/predicate/score.json","{\"condition\":\"minecraft:int_value_check\",\"value\":{\"type\":\"minecraft:score\",\"target\":{\"type\":\"minecraft:fixed\",\"name\":\"#n\"},\"score\":\"five\",\"fallback\":-1},\"test\":5}");
            put(pack,"data/lent/predicate/score_missing.json",Files.readString(pack.resolve("data/lent/predicate/score.json")).replace("\"test\":5","\"test\":-1"));
            put(pack,"data/lent/predicate/bad_score.json",Files.readString(pack.resolve("data/lent/predicate/score.json")).replace("{\"type\":\"minecraft:fixed\",\"name\":\"#n\"}","{\"type\":\"minecraft:context\",\"target\":\"this\"}"));
            put(pack,"data/lent/predicate/damaged.json",FIVE.replace("lent:box","damaged:box"));
            put(pack,"data/lent/predicate/open.json",FIVE.replace("lent:box","damaged:box").replace("\"test\":5","\"test\":{}"));
            put(pack,"data/lent/predicate/cycle.json",reference("lent:cycle2"));
            put(pack,"data/lent/predicate/cycle2.json",reference("lent:cycle"));
            put(pack,"data/lent/predicate/chance.json","{\"condition\":\"minecraft:random_chance\",\"chance\":1}");
            put(pack,"data/lent/predicate/malformed.json","{invalid");
            put(pack,"data/lent/function/kept.mcfunction","data modify storage lent:box v set value 4\n"
                    +"execute if predicate lent:five run data modify storage lent:other impossible set value 1\n"
                    +"execute store result storage lent:box v int 1 run data get storage lent:other five\n"
                    +"execute if predicate lent:five run data modify storage lent:other kept set value 1\n"
                    +"execute unless predicate lent:five run data modify storage lent:other impossible set value 2\n");
            // Exact native storage_commands.calx::lent:stored body.
            put(pack,"data/lent/function/stored.mcfunction","execute store result storage lent:box v int 1 run scoreboard players get #n five\n"
                    +"execute if predicate lent:five run data modify storage lent:other kept set value 1\n");
            Path damaged=root.resolve("data/damaged/command_storage.dat");Files.createDirectories(damaged.getParent());
            byte[] damagedBytes={1,2,3};Files.write(damaged,damagedBytes);
            Path file=root.resolve("data/lent/command_storage.dat");
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=open(save,assets,registry)){
                eq(save.dataPacks().enabled().contains("file/lent"),true);
                var r=new Runner(owner,save,root);
                for(var who:Arrays.asList(A,null)){
                    r.test("execute if predicate lent:five",false,who);
                    r.test("execute unless predicate lent:five",true,who);
                    r.test("execute if predicate lent:score_missing",true,who);
                    r.test("execute if predicate lent:open",true,who);
                }
                eq(Files.exists(file),false);
                for(String name:List.of("lent:missing","lent:cycle","lent:bad_score","lent:chance","lent:malformed","lent:damaged","lent:../five","{condition:\"minecraft:reference\",name:\"lent:five\"}")){
                    eq(r.exec("execute if predicate "+name+" run data modify storage lent:other impossible set value 3",2,true,A).isPresent(),false);
                    eq(r.exec("execute unless predicate "+name+" run data modify storage lent:other impossible set value 4",2,true,A).isPresent(),false);
                }
                eq(r.exec("execute if predicate lent:five",1,true,A).isPresent(),false);
                // The common typed execute owner now runs native selected
                // predicates with a real storage callback. A terminal false
                // condition yields 0; a fork rejected before its store never
                // attaches that callback. Isolate these native receipts from
                // lent's original physical journal witness.
                eq(r.exec("execute store result storage guard:probe false_condition int 1 if predicate lent:five",2,true,A).isPresent(),true);
                eq(save.commandStorageReader().read("guard","probe").children().get("false_condition"),new IntTag(0));
                eq(r.exec("execute if predicate lent:five store result storage guard:probe skipped int 1 run data get storage lent:box v",2,true,A).orElseThrow(),List.of());
                eq(save.commandStorageReader().read("guard","probe").children().containsKey("skipped"),false);
                eq(r.calls,List.of());eq(Files.exists(file),false);eq(Arrays.equals(damagedBytes,Files.readAllBytes(damaged)),true);
                save.rescueTick(1);r.mutate("data modify storage lent:other five set value 5");
                save.rescueTick(2);r.mutate("data modify storage lent:box v set value 5");
                // The world pack was captured before the owner started: a
                // later on-disk change does not become a live predicate.
                put(pack,"data/lent/predicate/five.json",FIVE.replace("\"test\":5","\"test\":6"));
                r.test("execute if predicate ref_five",true,A);
                r.test("execute if predicate lent:five",true,null);
                r.test("execute unless predicate lent:five",false,A);
                eq(r.exec("execute if predicate lent:five",2,false,A).orElseThrow(),List.of());
                var fork=r.exec("execute as @a if predicate lent:five",2,true,A).orElseThrow();
                eq(fork.size(),2);for(byte[] p:fork)eq(key(p),PASS);
                eq(r.exec("execute as @a unless predicate lent:five",2,true,A).orElseThrow(),List.of());
                eq(r.exec("execute unless predicate lent:five run data modify storage lent:other impossible set value 6",2,true,A).orElseThrow(),List.of());
                eq(r.calls,List.of());
                save.rescueTick(3);
                var result=r.exec("execute if predicate ref_five run execute unless predicate lent:score run data modify storage lent:other direct set value 1",2,true,A).orElseThrow();
                eq(result.size(),1);eq(r.calls,List.of("Peer1 2 data modify storage lent:other direct set value 1"));
                save.rescueTick(4);r.mutate("scoreboard objectives add five dummy");
                save.rescueTick(5);r.mutate("scoreboard players set #n five 5");
                r.test("execute if predicate lent:score",true,A);
                r.test("execute if predicate lent:score_missing",false,A);
                save.rescueTick(6);r.mutate("scoreboard players set #n five 0");
                r.test("execute if predicate lent:score",false,A);
                r.test("execute if predicate lent:score_missing",false,A);
                // Invoked as the existing positionless function owner. Store is
                // the previously admitted typed data-get; no new store target.
                save.rescueTick(7);r.dispatch("function lent:kept",4,false,null).orElseThrow();
                eq(r.calls,List.of("Peer1 2 data modify storage lent:other direct set value 1",
                        "console 2 data modify storage lent:other kept set value 1"));
                eq(save.commandStorageReader().read("lent","other").children().get("kept"),new IntTag(1));
                eq(save.commandStorageReader().read("lent","other").children().containsKey("impossible"),false);
                eq(save.commandStorageReader().read("lent","box").children().get("v"),new IntTag(5));
                StockStorageLootJournalWitness.verify(logs,file,6);
                StockStorageLootJournalWitness.verifyKey(logs,root.resolve("data/minecraft/scoreboard.dat"),"data/minecraft/scoreboard.dat",3);
                // Typed fixed-holder get uses the same existing scoreboard
                // read, not decoded localized feedback or a second dispatcher.
                save.rescueTick(8);r.mutate("scoreboard players set #n five -7");
                byte[] boardBefore=Files.readAllBytes(root.resolve("data/minecraft/scoreboard.dat"));
                var direct=r.board.execute("scoreboard players get #n five",2,true,A,PEERS,BOARD_ACCESS).orElseThrow();
                save.rescueTick(9);
                var returned=r.exec("execute store result storage lent:typed negative byte 2 run scoreboard players get #n five",2,true,A).orElseThrow();
                eq(returned.size(),1);eq(Arrays.equals(returned.getFirst(),direct.getFirst()),true);
                eq(r.exec("execute store success storage lent:typed success int 1 run scoreboard players get #n five",2,false,A).orElseThrow(),List.of());
                var reader=save.commandStorageReader();
                eq(reader.read("lent","typed").children().get("negative"),new ByteTag((byte)-14));
                eq(reader.read("lent","typed").children().get("success"),new IntTag(1));
                eq(Arrays.equals(boardBefore,Files.readAllBytes(root.resolve("data/minecraft/scoreboard.dat"))),true);
                save.rescueTick(10);r.mutate("scoreboard players set #n five 0");
                eq(r.exec("execute store result storage lent:typed zero int 1 run scoreboard players get #n five",2,false,null).orElseThrow(),List.of());
                eq(r.exec("execute store success storage lent:typed zero_success byte 1 run scoreboard players get #n five",2,false,null).orElseThrow(),List.of());
                eq(reader.read("lent","typed").children().get("zero"),new IntTag(0));
                eq(reader.read("lent","typed").children().get("zero_success"),new ByteTag((byte)1));
                save.rescueTick(11);r.mutate("scoreboard players set #n five -2147483648");
                eq(r.exec("execute store result storage lent:typed minimum double 0.5 run scoreboard players get #n five",2,false,A).orElseThrow(),List.of());
                eq(reader.read("lent","typed").children().get("minimum"),new DoubleTag(-1073741824.0));
                save.rescueTick(12);
                var absent=r.exec("execute store result storage lent:typed missing_objective int 1 run scoreboard players get #n missing",2,true,A).orElseThrow();
                eq(absent.size(),1);eq(feedback(absent.getFirst()).children().get("translate"),new StringTag("arguments.objective.notFound"));
                eq(reader.read("lent","typed").children().get("missing_objective"),new IntTag(0));
                eq(r.exec("execute store success storage lent:typed fork_missing byte 1 if data storage lent:other five run scoreboard players get #missing five",2,true,A).orElseThrow(),List.of());
                eq(reader.read("lent","typed").children().get("fork_missing"),new ByteTag((byte)0));
                eq(save.scoreReader().score("#missing","five"),OptionalInt.empty());
                // Refuse new holder scope and mutating score commands before
                // they can affect either saved owner.
                var unchanged=Files.readAllBytes(file);
                for(String terminal:List.of("scoreboard players get @s five","scoreboard players get @a five","scoreboard players get * five",
                        "scoreboard players get Peer1 five","scoreboard players set #n five 99","scoreboard players get #n five extra"))
                    eq(r.exec("execute store result storage lent:typed refused int 1 run "+terminal,2,true,A).isPresent(),false);
                eq(r.exec("execute store result storage lent:typed refused int 1 run scoreboard players get #n five",1,true,A).isPresent(),false);
                eq(Arrays.equals(unchanged,Files.readAllBytes(file)),true);
                save.rescueTick(13);r.mutate("data remove storage lent:other kept");
                r.mutate("data modify storage lent:box v set value 4");
                r.mutate("scoreboard players set #n five 5");
                eq(reader.read("lent","other").children().containsKey("kept"),false);
                // The original two-line native function, without changing
                // its scoreboard-returning command or the predicate.
                save.rescueTick(14);r.dispatch("function lent:stored",4,false,null).orElseThrow();
                eq(reader.read("lent","box").children().get("v"),new IntTag(5));
                eq(reader.read("lent","other").children().get("kept"),new IntTag(1));
                eq(r.calls,List.of("Peer1 2 data modify storage lent:other direct set value 1",
                        "console 2 data modify storage lent:other kept set value 1",
                        "console 2 data modify storage lent:other kept set value 1"));
                StockStorageLootJournalWitness.verify(logs,file,17);
                StockStorageLootJournalWitness.verifyKey(logs,root.resolve("data/minecraft/scoreboard.dat"),"data/minecraft/scoreboard.dat",7);
                // Restore file before the cold owner captures it.
                put(pack,"data/lent/predicate/five.json",FIVE);
            }
            byte[] after=Files.readAllBytes(file);
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",16L<<20);
                var owner=open(save,assets,registry)){
                var r=new Runner(owner,save,root);
                r.test("execute if predicate ref_five",true,A);
                r.test("execute if predicate lent:five",true,null);
                r.test("execute if predicate lent:score",true,A);
                r.test("execute if predicate lent:score_missing",false,A);
                eq(save.commandStorageReader().read("lent","typed").children().get("negative"),new ByteTag((byte)-14));
                eq(save.commandStorageReader().read("lent","typed").children().get("zero_success"),new ByteTag((byte)1));
                eq(save.commandStorageReader().read("lent","typed").children().get("minimum"),new DoubleTag(-1073741824.0));
                eq(save.commandStorageReader().read("lent","typed").children().get("fork_missing"),new ByteTag((byte)0));
                eq(save.commandStorageReader().read("lent","other").children().get("direct"),new IntTag(1));
                eq(save.commandStorageReader().read("lent","other").children().get("kept"),new IntTag(1));
                eq(save.commandStorageReader().read("lent","other").children().containsKey("impossible"),false);
                eq(r.calls,List.of());eq(Arrays.equals(after,Files.readAllBytes(file)),true);
                var disabled=calcite.pack.ServerDataPacks.open(root,Optional.of(new LevelData.DataPacks(List.of("vanilla"),List.of("file/lent"))),LevelData.VANILLA_FEATURES);
                var loot=owner.blockLoot().orElseThrow().withSelectedStorageBlockLoot(disabled,
                        (ns,path)->{throw new AssertionError("disabled predicate read");});
                try{loot.selectedLensPredicate("lent:five");throw new AssertionError("disabled predicate compiled");}
                catch(StockBlockLoot.UnsupportedLoot expected){}
            }
            System.out.println("selected named deterministic execute conditions: 19 direct feedback checks plus fork/quiet/redirect checks, 19 predicate +7 fixed-score store refusals plus disabled pack, 3 existing-dispatch effects, 17 exact storage +7 scoreboard journal writes and cold owner; exact native lent:stored function, typed signed/zero/failed results");
        }finally{
            try(var walk=Files.walk(temp)){for(var p:walk.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}
        }
    }
}
