package calcite.wire;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import static calcite.wire.PlayRecipeBookPackets.*;
import static calcite.wire.PlayRecipeBookPackets.Category.*;
import static calcite.wire.PlayRecipeBookPackets.Tab.*;

public final class PlayRecipeBookPacketsTest {
    private static final HexFormat HEX=HexFormat.of();
    private static final String STICKS="test:sticks", SHAPED="test:shaped", SMELT="test:smelt",
            SPECIAL="test:special", TRANSMUTE="test:transmute", CUT="test:cut", UNKNOWN="test:no_such_recipe";
    private static final int OAK=75, STICK=1083, TABLE=417, TORCH=407,
            DIAMOND=1035, PAPER=1169, IRON_ORE=107, IRON=1041, FURNACE_ITEM=419,
            STONE=1, SLAB=367, STONECUTTER_ITEM=1539;

    public static void main(String[] args) throws Exception {
        var nativeRows=rows("recipe-book-wire-779.txt");
        var catalog=catalog();
        var book=new PlayerRecipeBook(catalog);
        initial(nativeRows,"empty",book);
        change(nativeRows,book,"crafting",CRAFTING,true,false);
        change(nativeRows,book,"furnace",FURNACE,true,true);
        change(nativeRows,book,"blast",BLAST_FURNACE,false,true);
        change(nativeRows,book,"smoker",SMOKER,false,false);
        var unlocked=book.grant(List.of(TRANSMUTE,STICKS,SPECIAL,SMELT,STICKS,UNKNOWN)).orElseThrow();
        check(unlocked.entries().stream().map(Entry::displayId).toList().equals(List.of(3,4,0,2))
                && !unlocked.entries().get(2).notification() && !book.knows(SPECIAL), "native grant flags and order");
        add(nativeRows,"grant",unlocked);
        initial(nativeRows,"before_seen",book);
        seen(nativeRows,book,"one_of_two",4);
        seen(nativeRows,book,"negative_display",-1);
        seen(nativeRows,book,"unknown_display",5000);
        check(!book.highlighted(TRANSMUTE) && book.knows(TRANSMUTE) && !book.knows(UNKNOWN),"seen updates all siblings only");
        initial(nativeRows,"after_seen",book);
        var removed=book.remove(List.of(STICKS,STICKS,TRANSMUTE,SPECIAL,UNKNOWN)).orElseThrow();
        var drop=nativeRows.remove("r:drop");
        check(readRemove(drop).equals(removed) && removed.displays().equals(List.of(0,3,4)) && Arrays.equals(drop,writeRemove(removed)),
                "native removal order for all sibling displays");
        check(!book.knows(TRANSMUTE) && !book.highlighted(TRANSMUTE),"remove clears known and highlight");
        initial(nativeRows,"reduced",book);
        add(nativeRows,"relearn",book.grant(List.of(SHAPED,CUT,TRANSMUTE)).orElseThrow());
        initial(nativeRows,"final",book);
        check(book.remove(List.of(SPECIAL,UNKNOWN)).isEmpty() && book.grant(List.of(SHAPED,TRANSMUTE)).isEmpty(),"no redundant packet");
        check(nativeRows.isEmpty(),"complete native recipe book capture");

        var seeded=PlayerRecipeBook.fromDecoded(catalog,List.of(SHAPED,SMELT,SHAPED,UNKNOWN),List.of(SHAPED),book.settings());
        check(seeded.snapshot().entries().stream().map(Entry::highlighted).toList().equals(List.of(true,false)),
                "predecoded known order and separate highlight state");
        removedResult(catalog);
        selectors();
        smithing();
        stewPatch();
        negative(unlocked);
        System.out.println("Recipe book: 20 exact original bodies, multi-display highlights, removal/relearn, detached removed-result recovery, typed stock displays.");
    }

    private static Map<String,byte[]> rows(String file) throws Exception {
        var nativeRows=new LinkedHashMap<String,byte[]>();
        try (var input=PlayRecipeBookPacketsTest.class.getResourceAsStream("/calcite/wire/"+file);
             var lines=new BufferedReader(new InputStreamReader(input,StandardCharsets.UTF_8))) {
            for (String line; (line=lines.readLine())!=null;) {
                var parts=line.split(" ");
                check(nativeRows.put(parts[0]+":"+parts[1],HEX.parseHex(parts[2]))==null,"duplicate native row");
            }
        }
        return nativeRows;
    }

    private static void removedResult(PlayerRecipeBook.Catalog catalog) throws Exception {
        var rows=rows("recipe-book-removed-result-779.txt");
        var b=new PlayerRecipeBook(new PlayerRecipeBook.Catalog(List.of()));
        check(!b.learnRemovedResult(SPECIAL,true) && !b.knows(SPECIAL),"old special never learned");
        check(b.grant(List.of(CUT)).isEmpty() && !b.knows(CUT),"plain unknown grant still ignored");
        check(b.learnRemovedResult(CUT,false) && !b.learnRemovedResult(CUT,false)
                && b.learnRemovedResult(TRANSMUTE,false) && b.knows(CUT) && b.knows(TRANSMUTE),
                "completed removed results learned once");
        check(b.snapshot().entries().isEmpty(),"removed result has no current display");
        b.accept(new Seen(5));
        packed(rows,"removed",b);
        initial(rows,"removed",b);
        var returned=b.reloaded(catalog);
        check(returned.knows(CUT) && returned.knows(TRANSMUTE) && returned.highlighted(CUT)
                && returned.highlighted(TRANSMUTE),"restored recipes use current displays with saved highlights");
        packed(rows,"returned",returned);
        initial(rows,"returned",returned);
        var present=new PlayerRecipeBook(catalog);
        check(!present.learnRemovedResult(CUT,false) && !present.knows(CUT),"current catalog uses ordinary grants");
        check(rows.isEmpty(),"complete native removed-result capture");
    }

    private static void packed(Map<String,byte[]> rows,String label,PlayerRecipeBook book) throws Exception {
        byte[] expected=rows.remove("n:"+label);
        check(NbtCodec.readNetwork(expected).equals(book.pack()) && Arrays.equals(expected,NbtCodec.writeNetwork(book.pack())),
                "exact native removed-result save "+label);
    }

    private static PlayerRecipeBook.Catalog catalog() throws Exception {
        var sticks=entry(0,new Shapeless(List.of(slot(OAK)),new Stack(STICK,4),new Item(TABLE)),
                0,CRAFTING_MISC,holder(OAK));
        var shaped=entry(1,new Shaped(3,1,List.of(slot(STICK),SimpleSlot.EMPTY,slot(STICK)),new Stack(TORCH,2),new Item(TABLE)),
                0,CRAFTING_REDSTONE,holder(STICK),holder(STICK));
        var smelt=entry(2,new Furnace(slot(IRON_ORE),SimpleSlot.ANY_FUEL,new Stack(IRON,1),new Item(FURNACE_ITEM),250,0.75f),
                1,FURNACE_MISC,holder(IRON_ORE));
        var first=entry(3,new Shapeless(List.of(slot(DIAMOND),slot(STICK)),new Stack(PAPER,2),new Item(TABLE)),
                0,CRAFTING_MISC,holder(DIAMOND),holder(STICK),holder(STICK));
        var second=entry(4,new Shapeless(List.of(slot(DIAMOND),slot(STICK),slot(STICK)),new Stack(PAPER,3),new Item(TABLE)),
                0,CRAFTING_MISC,holder(DIAMOND),holder(STICK),holder(STICK));
        var cut=entry(5,new Stonecutter(slot(STONE),new Stack(SLAB,2),new Item(STONECUTTER_ITEM)),-1,STONECUTTER,holder(STONE));
        return new PlayerRecipeBook.Catalog(List.of(new PlayerRecipeBook.Recipe(STICKS,false,false,List.of(sticks)),
                new PlayerRecipeBook.Recipe(SHAPED,false,true,List.of(shaped)),
                new PlayerRecipeBook.Recipe(SMELT,false,true,List.of(smelt)),
                new PlayerRecipeBook.Recipe(SPECIAL,true,false,List.of()),
                new PlayerRecipeBook.Recipe(TRANSMUTE,false,true,List.of(first,second)),
                new PlayerRecipeBook.Recipe(CUT,false,true,List.of(cut))));
    }

    private static Item unused() { return new Item(0); }
    private static Items holder(int item) { return new Items(List.of(item)); }
    private static Slot slot(int item) { return new IngredientSlot(holder(item)); }

    private static Entry entry(int id,Display display,int group,Category type,Ingredient... contents) {
        return new Entry(id,display,group<0?OptionalInt.empty():OptionalInt.of(group),type,
                Optional.of(List.of(contents)),false,false);
    }

    private static void initial(Map<String,byte[]> fixtures,String label,PlayerRecipeBook book) throws Exception {
        var bytes=book.initialPackets();
        byte[] settings=fixtures.remove("s:"+label);
        check(readWholeSettings(settings).equals(book.settings()) && Arrays.equals(settings,bytes.get(0)),
                "exact native complete tab settings "+label);
        add(fixtures,label,book.snapshot());
        check(readAdd(bytes.get(1)).equals(book.snapshot()),"initial packet order and replacing book");
    }

    private static PlayRecipePackets.BookSettings readWholeSettings(byte[] data) throws ProtocolException {
        return PlayRecipePackets.readBookSettings(data);
    }

    private static void change(Map<String,byte[]> fixtures,PlayerRecipeBook book,String label,Tab tab,boolean open,boolean filters) throws Exception {
        var data=fixtures.remove("c:"+label);
        var expected=new ChangeSettings(tab,new PlayRecipePackets.BookTab(open,filters));
        check(readChange(data).equals(expected) && Arrays.equals(data,writeChange(expected)),"exact native tab edit");
        book.accept(expected);
    }

    private static void seen(Map<String,byte[]> fixtures,PlayerRecipeBook book,String label,int id) throws Exception {
        var data=fixtures.remove("v:"+label);
        var seen=new Seen(id);
        check(readSeen(data).equals(seen) && Arrays.equals(data,writeSeen(seen)),"exact native seen "+label);
        book.accept(seen);
    }

    private static void add(Map<String,byte[]> fixtures,String label,Add expected) throws Exception {
        var data=fixtures.remove("a:"+label);
        check(readAdd(data).equals(expected) && Arrays.equals(data,writeAdd(expected)) &&
                Arrays.equals(data,PlayRecipePackets.writeBookAdd(packAdd(expected))),"exact native recipe add "+label);
    }

    private static void selectors() throws Exception {
        var input = new OnlyWithComponent(slot(OAK),47);
        var dye = new Shapeless(List.of(input),new Dyed(input,new WithAnyPotion(new Stack(STICK,1))),unused());
        var add = new Add(List.of(entry(0,dye,-1,CRAFTING_MISC)),false);
        var body = writeAdd(add);
        check(readAdd(body).equals(add),"selector children and component ID round trip");
        for (int i=0;i<body.length;i++) {
            var truncated=Arrays.copyOf(body,i);
            reject(() -> readAdd(truncated),"truncated selector body");
        }
        var bad = new Shapeless(List.of(new OnlyWithComponent(slot(OAK),-1)),unused(),unused());
        reject(() -> writeAdd(new Add(List.of(entry(0,bad,-1,CRAFTING_MISC)),false)),
                "negative selector component ID");

        Slot nested=SimpleSlot.EMPTY;
        for(int i=0;i<9;i++) nested=new WithAnyPotion(nested);
        var deep = new Shapeless(List.of(nested),unused(),unused());
        reject(() -> writeAdd(new Add(List.of(entry(0,deep,-1,CRAFTING_MISC)),false)),
                "deep potion selector");
    }

    private static void smithing() throws Exception {
        var empty=SimpleSlot.EMPTY;
        var trim=new SmithingDisplay(empty,slot(IRON),slot(DIAMOND),new SmithingTrim(slot(IRON),slot(DIAMOND),0),unused());
        var add=new Add(List.of(entry(0,trim,-1,SMITHING)),false);
        check(readAdd(writeAdd(add)).equals(add),"smithing holder uses registry ID plus one");
        for (int pattern : new int[]{-1,Integer.MAX_VALUE}) {
            var bad=new SmithingDisplay(empty,slot(IRON),slot(DIAMOND),new SmithingTrim(slot(IRON),slot(DIAMOND),pattern),unused());
            reject(() -> writeAdd(new Add(List.of(entry(0,bad,-1,SMITHING)),false)),"invalid pattern holder ID");
        }
        var inline=new PacketWriter().varInt(0x4c).varInt(1).varInt(0).varInt(4)
                .varInt(0).varInt(0).varInt(0).varInt(8).varInt(0).varInt(0).varInt(0)
                .varInt(0).varInt(0).varInt(SMITHING.ordinal()).bool(false).u8(0).bool(false).toByteArray();
        reject(() -> readAdd(inline),"inline marker must not be treated as registry ID zero");
    }

    private static void stewPatch() throws Exception {
        var stew=new StewStack(1,List.of(new StewEffect(11,60),new StewEffect(14,-1)));
        for (var result : List.of(stew,new StewStack(1,List.of()))) {
            var preview=new Shapeless(List.of(),result,unused());
            var add=new Add(List.of(entry(0,preview,-1,CRAFTING_MISC)),false);
            var encoded=writeAdd(add);
            check(readAdd(encoded).equals(add),"stew patch preserves ordered signed durations and presence");
            for (int i=0;i<encoded.length;i++) {
                var truncated=Arrays.copyOf(encoded,i);
                reject(() -> readAdd(truncated),"truncated stew patch");
            }
        }
        reject(() -> readAdd(patch(1518,1,0,55)),"other added component");
        reject(() -> readAdd(patch(1518,1,1,56)),"removed component");
        reject(() -> readAdd(patch(1518,2,0,56)),"second added component");
        reject(() -> readAdd(patch(1,1,0,56)),"stew component on another recipe template item");
        var large=new StewStack(1,java.util.Collections.nCopies(17,new StewEffect(1,1)));
        reject(() -> writeAdd(new Add(List.of(entry(0,new Shapeless(List.of(),large,unused()),-1,CRAFTING_MISC)),false)),
                "stew effect list over budget");
    }

    private static byte[] patch(int item, int added, int removed, int component) {
        return new PacketWriter().varInt(0x4c).varInt(1).varInt(0).varInt(0).varInt(0)
                .varInt(5).varInt(item).varInt(1).varInt(added).varInt(removed).varInt(component)
                .varInt(1).varInt(11).varInt(60).varInt(0).varInt(0).varInt(CRAFTING_MISC.ordinal()).bool(false).u8(0)
                .bool(false).toByteArray();
    }

    private static void negative(Add valid) throws Exception {
        var bytes=writeAdd(valid);
        for (int i=0; i<bytes.length; i++) {
            var truncated=Arrays.copyOf(bytes,i);
            reject(() -> readAdd(truncated),"trailing truncation");
        }
        var unknownDisplay=bytes.clone();
        unknownDisplay[3]=5;
        reject(() -> readAdd(unknownDisplay),"unsupported display kind");
        reject(() -> readAdd(Arrays.copyOf(bytes,bytes.length+1)),"trailing add bytes");
        reject(() -> readChange(HEX.parseHex("2f040000")),"unknown tab");
        reject(() -> readSeen(HEX.parseHex("300001")),"seen trailing data");
        reject(() -> writeAdd(new Add(List.of(valid.entries().getFirst(),valid.entries().getFirst()),false)),"duplicate display");
        Slot nested=SimpleSlot.EMPTY;
        for(int i=0;i<10;i++) nested=new Composite(List.of(nested));
        var bad=entry(0,new Shapeless(List.of(nested),unused(),unused()),0,CRAFTING_MISC);
        reject(() -> writeAdd(new Add(List.of(bad),false)),"nested display too deep");
    }

    @FunctionalInterface private interface Checked { void run() throws Exception; }
    private static void reject(Checked action,String label) throws Exception {
        try { action.run(); } catch (ProtocolException ok) { return; }
        throw new AssertionError("Accepted "+label);
    }
    private static void check(boolean pass,String label) { if(!pass) throw new AssertionError(label); }
}
