package calcite.runtime;

import calcite.data.JsonReader;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.function.Consumer;

/** Native recipe command displays, awards and actual player file owners. */
public final class StockRecipeCommandOrderTest {
    private static final String MAP="minecraft:map_cloning",SPECIAL="minecraft:black_banner_duplicate";
    private static void check(boolean ok,String what){if(!ok)throw new AssertionError(what);}
    private static String sha(byte[] bytes)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));}
    private static CompoundTag seed(){
        var items=new ListTag(8,List.of(new StringTag(SPECIAL)));
        return new CompoundTag(Map.of("recipeBook",new CompoundTag(Map.of("recipes",items,"toBeDisplayed",items))));
    }
    private static final class Owner {
        PlayerRecipeBook book;
        PlayerAdvancementLedger ledger;
        final List<String> known=new ArrayList<>();
        final List<byte[]> sends=new ArrayList<>();
        Owner(PlayerRecipeBook book,PlayerAdvancementLedger ledger){this.book=book;this.ledger=ledger;}
        void learned(String id){
            check(book.knows(id),"book updated before owner trigger");
            known.add(id);
            for(var reward:ledger.recipe(id,1760000000000L))for(String recipe:reward.recipes())
                try{var nested=edit(true,recipe);check(nested.changed()==0&&nested.packets().isEmpty(),"stock self reward");}
                catch(IOException fail){throw new java.io.UncheckedIOException(fail);}
        }
        StockRecipeBookEdit.Result edit(boolean give,String id)throws IOException{
            var result=StockRecipeBookEdit.apply(book,give,id,this::learned);
            sends.addAll(result.packets());
            return result;
        }
    }
    private static String line(String label,int count,byte[] bytes)throws Exception {
        return label+"\t"+count+"\t"+sha(bytes)+"\n";
    }
    private static String result(String label,StockRecipeBookEdit.Result result)throws Exception {
        check(result.packets().size()==(result.changed()>0?1:0),"native sends only displays");
        return line(label,result.changed(),result.packets().isEmpty()?new byte[0]:result.packets().getFirst());
    }
    private static String awardHash(byte[] snapshot)throws Exception{
        var fields=(Map<?,?>)JsonReader.parseDocument(new String(snapshot,StandardCharsets.UTF_8));
        var ids=new StringBuilder();int n=0;
        for(var key:fields.keySet())if(!key.equals("DataVersion")){ids.append(key).append('\n');n++;}
        return line("awards",n,ids.toString().getBytes(StandardCharsets.UTF_8));
    }
    private static void persist(Path world,UUID id,Owner owner)throws Exception{
        var saves=new PlayerSaveFiles(world.resolve("players/data"),java.time.Clock.systemUTC());
        var data=PlayerSaveFiles.withPose(new CompoundTag(Map.of("recipeBook",owner.book.pack())),
            "minecraft:overworld",new SavedPlayerPosition.Position(0,64,0),new SavedPlayerPosition.Rotation(0,0));
        saves.save(id,data);
        new PlayerProgressFiles(world).saveAdvancementsSnapshot(id,owner.ledger.snapshot(),bytes->{});
    }
    private static Owner reopen(Path world,UUID id,PlayerRecipeBook.Catalog book,StockAdvancementCatalog criteria)throws Exception{
        var save=PlayerSaveFiles.readOnly(world.resolve("players/data")).load(id).orElseThrow();
        var progress=new PlayerProgressFiles(world).load(PlayerProgressFiles.Kind.ADVANCEMENTS,id).orElseThrow();
        return new Owner(PlayerRecipeBook.fromSaved(book,save.data()).orElseThrow(),new PlayerAdvancementLedger(criteria,progress));
    }
    private static PreparedCohortService.Player peer(long n,String name){
        var p=new Vec3(0,64,0);var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(p,zero,true,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,p,p,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,n),name,(int)n,"minecraft:overworld",motion);
    }
    private static void feedback(PlayerRecipeBook.Catalog book,StockAdvancementCatalog criteria)throws Exception{
        var a=peer(1,"Alpha");var b=peer(2,"Beta");
        var owners=Map.of(a.id(),new Owner(new PlayerRecipeBook(book),new PlayerAdvancementLedger(criteria,null)),
                          b.id(),new Owner(new PlayerRecipeBook(book),new PlayerAdvancementLedger(criteria,null)));
        owners.get(a.id()).edit(true,MAP);
        var access=new PreparedCohortService.CommandAccess(){
            public boolean give(List<UUID> who,ScalarItemStacks.Stack item,int count){throw new AssertionError();}
            public int editRecipes(List<UUID> who,boolean give,String key)throws IOException{
                check(who.size()==1,"per-target display result");
                return owners.get(who.getFirst()).edit(give,key).changed();
            }
        };
        var packets=StockLootRecipeCommands.execute("recipe give @a "+MAP,2,true,a,List.of(a,b),null,access).orElseThrow();
        var text=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        check(text.children().get("translate").equals(new StringTag("commands.recipe.give.success.single")),"affected target alone");
        var args=(ListTag)text.children().get("with");
        check(calcite.command.BlockSavedText.unwrap(args.elements().getFirst()).equals(new IntTag(8)),"eight displays");
        packets=StockLootRecipeCommands.execute("recipe give @a "+MAP,2,true,a,List.of(a,b),null,access).orElseThrow();
        text=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        if(text.children().get("extra") instanceof ListTag nested)text=(CompoundTag)nested.elements().getFirst();
        check(text.children().get("translate").equals(new StringTag("commands.recipe.give.failed"))&&
                !text.children().containsKey("with"),"native no-change feedback has no args");
        packets=StockLootRecipeCommands.execute("recipe take @a "+MAP,2,true,a,List.of(a,b),null,access).orElseThrow();
        text=(CompoundTag)PlayChatPresentation.decodeSystem(packets.getFirst()).content();
        check(text.children().get("translate").equals(new StringTag("commands.recipe.take.success.multiple")),"two affected targets");
        args=(ListTag)text.children().get("with");
        check(calcite.command.BlockSavedText.unwrap(args.elements().getFirst()).equals(new IntTag(16))&&
                calcite.command.BlockSavedText.unwrap(args.elements().get(1)).equals(new IntTag(2)),"display and affected counts");
        check(StockLootRecipeCommands.execute("recipe take @s "+MAP,1,true,a,List.of(a,b),null,access).isEmpty(),"same op gate");
    }
    public static void main(String[] args)throws Exception{
        String config=System.getenv("CALCITE_TEST_PLAY_ASSETS");
        if(config==null){calcite.test.StandaloneSkip.missing("CALCITE_TEST_PLAY_ASSETS");return;}
        var assets=Path.of(config);
        var catalog=PinnedStockRecipeBook.load(assets.resolve("recipe-book.tsv")).catalog();
        var criteria=StockAdvancementCatalog.load(assets.resolve("server-26.4.1.jar"),
                PinnedVanillaRegistrySnapshot.load(assets.resolve("registry-wire-779.bin")));
        var owner=new Owner(PlayerRecipeBook.fromSaved(catalog,seed()).orElseThrow(),new PlayerAdvancementLedger(criteria,null));
        var witness=new StringBuilder();
        witness.append(result("map",owner.edit(true,MAP)));
        witness.append(result("repeat",owner.edit(true,MAP)));
        witness.append(result("all",owner.edit(true,"*")));
        check(owner.known.size()==1791&&owner.known.getFirst().equals(MAP),"all native unlocks once, command order");
        witness.append(line("full-save",1792,NbtCodec.writeNetwork(owner.book.pack())));
        witness.append(awardHash(owner.ledger.snapshot()));
        var player=new UUID(0,17);Path temp=Files.createTempDirectory("stock-recipe-cmd");
        try{
            persist(temp,player,owner);
            owner=reopen(temp,player,catalog,criteria);
            check(owner.ledger.snapshot()==null&&owner.book.knows(SPECIAL)&&owner.book.knows(MAP),"cold owner");
            witness.append(result("take-map",owner.edit(false,MAP)));
            witness.append(result("take-all",owner.edit(false,"*")));
            witness.append(line("empty-save",0,NbtCodec.writeNetwork(owner.book.pack())));
            check(!owner.book.knows(SPECIAL),"wildcard removed saved special");
            owner.edit(true,MAP);check(owner.ledger.snapshot()==null,"cold learned again without advancement repeat");
        }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
        var only=new Owner(PlayerRecipeBook.fromSaved(catalog,seed()).orElseThrow(),new PlayerAdvancementLedger(criteria,null));
        witness.append(result("take-special",only.edit(false,"*")));
        witness.append(line("empty-special",0,NbtCodec.writeNetwork(only.book.pack())));
        try(var in=Objects.requireNonNull(StockRecipeCommandOrderTest.class.getResourceAsStream("stock-recipe-command-native.tsv"))){
            check(new String(in.readAllBytes(),StandardCharsets.UTF_8).equals(witness.toString()),witness.toString());
        }
        feedback(catalog,criteria);
        System.out.println("native stock recipe command: 1791 identities, 1798 displays, cold player NBT/progress and affected target counts");
    }
}
