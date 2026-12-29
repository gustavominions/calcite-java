package calcite.runtime;

import calcite.LocatorStockWorldFixture;
import calcite.command.BlockSavedText;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.world.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Actual named random owner plus the existing typed storage-result callback, not a detached RNG. */
public final class StockNamedRandomResultOwnerTest {
    private static final String RNG="data/minecraft/random_sequences.dat",STORAGE="data/fixture/command_storage.dat";
    private static final String OUT="execute store result storage fixture:target ";
    private static final String TERMINAL=" run random value ";
    private static void eq(Object want,Object got){if(!Objects.equals(want,got))throw new AssertionError(want+" != "+got);}
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static PreparedCohortService.Player player(){
        var pos=new Vec3(0.5,64,0.5);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,1),"Fixture",1,"minecraft:overworld",motion,0,-1,0,-1,20);
    }
    private static CompoundTag data(byte[] payload)throws Exception{
        var root=(CompoundTag)NbtCodec.readCompressedNamed(new ByteArrayInputStream(payload),NbtCodec.DEFAULT_LIMITS).tag();
        return (CompoundTag)root.children().get("data");
    }
    private static CompoundTag target(byte[] payload)throws Exception{
        return (CompoundTag)((CompoundTag)data(payload).children().get("contents")).children().get("target");
    }
    private static CompoundTag message(List<byte[]> packets)throws Exception{
        eq(1,packets.size());var tag=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(tag.children().get("extra") instanceof ListTag l)tag=(CompoundTag)l.elements().getFirst();
        return tag;
    }
    private static final class Runner{
        final SavedWorldStart save;final PreparedCohortService.TicketedWorld world;
        final StockDataCommands storage;final PreparedCohortService.Player source=player();
        final SavedRandomSequences rng;final Path root;
        final List<CompoundTag> callbackImages=new ArrayList<>();final List<byte[]> rngImages=new ArrayList<>();
        final Map<String,Tag> expected=new LinkedHashMap<>();int rows,turn,checkpoints,zero;
        Runner(SavedWorldStart save,PreparedCohortService.TicketedWorld world,Path root)throws Exception{
            this.save=save;this.world=world;this.root=root;storage=new StockDataCommands(root);storage.bind(save);
            rng=world.randomSequences().orElseThrow();eq(42L,save.commandSeed());
        }
        Optional<List<byte[]>> run(String command,int permission,PreparedCohortService.Player p)throws Exception{
            return StockExecuteCommand.execute(command,permission,true,p,p==null?List.of():List.of(p),world,null,storage,null,
                    (nested,who,others)->{throw new AssertionError("unexpected generic dispatcher "+nested);});
        }
        void refused(String command,int permission,PreparedCohortService.Player p)throws Exception{
            var before=rng.packed();boolean dirty=rng.dirty();byte[] raw=Files.readAllBytes(root.resolve(STORAGE));
            eq(Optional.empty(),run(command,permission,p));eq(before,rng.packed());eq(dirty,rng.dirty());
            check(Arrays.equals(raw,Files.readAllBytes(root.resolve(STORAGE))),"refusal wrote storage");
        }
        void controls()throws Exception{
            String named=OUT+"control int 1"+TERMINAL+"0..999 fixture:blocked";
            refused(named,1,source);refused(named,2,null);
            refused(OUT+"control int 1"+TERMINAL+"0..999",2,source);
            refused(OUT+"control int 1 run random roll 0..999 fixture:blocked",2,source);
            refused(OUT+"control int 1 run random reset fixture:a",2,source);
            refused(OUT+"control int 1"+TERMINAL+"broken fixture:blocked",2,source);
            refused(OUT+"bad[ int 1"+TERMINAL+"0..999 fixture:blocked",2,source);
            refused("execute as @e[type=minecraft:item] store result storage fixture:target control int 1"+TERMINAL+"0..999 fixture:blocked",2,source);
            var before=rng.packed();byte[] raw=Files.readAllBytes(root.resolve(STORAGE));
            var none=run("execute if data storage fixture:target absent store result storage fixture:target control int 1"+
                    TERMINAL+"0..999 fixture:blocked",2,source).orElseThrow();
            eq(List.of(),none);eq(before,rng.packed());check(!rng.completionNames().contains("fixture:blocked"),"false branch opened sequence");
            check(Arrays.equals(raw,Files.readAllBytes(root.resolve(STORAGE))),"false branch wrote storage");
        }
        void step(String[] f)throws Exception{
            String label=f[1],name=f[2];int lo=Integer.parseInt(f[3]),hi=Integer.parseInt(f[4]),value=Integer.parseInt(f[6]);
            boolean success=Boolean.parseBoolean(f[7]),dirty=Boolean.parseBoolean(f[8]);
            var range=lo==hi?Integer.toString(lo):lo+".."+hi;
            var cmd=OUT+"r"+label+" int 1 store success storage fixture:target s"+label+" byte 1"+TERMINAL+range+" "+name;
            save.rescueTick(++turn);
            var reply=run(cmd,2,source).orElseThrow(()->new AssertionError("typed random refused "+cmd));
            var packet=message(reply);eq(new StringTag(f[5]),packet.children().get("translate"));
            if(success){
                eq(new IntTag(value),BlockSavedText.unwrap(((ListTag)packet.children().get("with")).elements().getFirst()));
                if(value==0)zero++;
            }
            expected.put("r"+label,new IntTag(value));callbackImages.add(new CompoundTag(new LinkedHashMap<>(expected)));
            expected.put("s"+label,new ByteTag((byte)(success?1:0)));callbackImages.add(new CompoundTag(new LinkedHashMap<>(expected)));
            eq(StockStoragePathTest.tag(f[9]),rng.packed());eq(dirty,rng.dirty());
            eq(StockStoragePathTest.tag(f[10]),new CompoundTag(expected));
            eq(new CompoundTag(expected),save.commandStorageReader().read("fixture","target"));
            eq(new CompoundTag(expected),target(Files.readAllBytes(root.resolve(STORAGE))));
            if(!dirty&&!rngImages.isEmpty())check(Arrays.equals(rngImages.getLast(),Files.readAllBytes(root.resolve(RNG))),"invalid draw changed durable RNG");
            rows++;
        }
        void checkpoint(String[] f)throws Exception{
            save.rescueTick(++turn);world.checkpointLocalWorld();
            eq(false,rng.dirty());eq(StockStoragePathTest.tag(f[1]),rng.packed());
            byte[] raw=Files.readAllBytes(root.resolve(RNG));eq(rng.packed(),data(raw));rngImages.add(raw);checkpoints++;
        }
    }
    public static void main(String[] args)throws Exception{
        String cfg=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(cfg==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(cfg);var registry=PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin"));
        var tmp=Files.createTempDirectory("stock-named-random-result");var root=tmp.resolve("world");var logs=Files.createDirectory(tmp.resolve("rescue"));
        try{
            StockWorldInitializer.createFlat(root,assets,42);Runner r;byte[] lastRandom,lastStorage;
            try(var save=SavedWorldStart.openWithRescueJournal(root,logs,"world",32L<<20)){
                save.registry(registry);
                try(var world=LocatorStockWorldFixture.factory(assets,registry,new LiveBlockPublications(),new TickRate()).open(save)){
                    world.bindEntityIds(new StockEntityIds(),12345L);r=new Runner(save,world,root);
                    try(var input=Objects.requireNonNull(StockNamedRandomResultOwnerTest.class.getResourceAsStream("/calcite/runtime/stock-named-random-result-native.tsv"))){
                        for(String line:new String(input.readAllBytes(),StandardCharsets.UTF_8).split("\n")){
                            var f=line.split("\t",-1);
                            if(f[0].equals("d")){r.step(f);if(r.rows==1)r.controls();}
                            else if(f[0].equals("c"))r.checkpoint(f);
                            else throw new AssertionError(line);
                        }
                    }
                    eq(15,r.rows);eq(3,r.checkpoints);check(r.zero>0,"missing zero-success draw control");
                    lastRandom=Files.readAllBytes(root.resolve(RNG));lastStorage=Files.readAllBytes(root.resolve(STORAGE));
                }
            }
            var stored=StockNamedRandomJournalWitness.receipts(logs,STORAGE);eq(30,stored.size());
            for(int i=0;i<stored.size();i++)eq(r.callbackImages.get(i),target(stored.get(i)));
            check(Arrays.equals(lastStorage,stored.getLast()),"last storage journal differs");
            var random=StockNamedRandomJournalWitness.receipts(logs,RNG);
            check(random.size()>=r.rngImages.size(),"missing RNG checkpoints");
            for(int i=0;i<r.rngImages.size();i++)check(Arrays.equals(r.rngImages.get(i),random.get(random.size()-r.rngImages.size()+i)),"RNG journal checkpoint differs");
            try(var cold=SavedWorldStart.open(root)){
                cold.registry(registry);var reopened=cold.prepareStockRandomSequences().values();eq(r.rng.packed(),reopened.packed());eq(false,reopened.dirty());
                eq(new CompoundTag(r.expected),cold.commandStorageReader().read("fixture","target"));
                check(Arrays.equals(lastRandom,Files.readAllBytes(root.resolve(RNG)))&&Arrays.equals(lastStorage,Files.readAllBytes(root.resolve(STORAGE))),"cold physical values differ");
            }
            System.out.println("15 native named random typed draws/errors, 3 RNG checkpoints, 30 ordered storage callback records, zero-success="+r.zero+", eight scope refusals + false branch, cold exact RNG/storage bytes");
        }finally{try(var paths=Files.walk(tmp)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
    }
}
