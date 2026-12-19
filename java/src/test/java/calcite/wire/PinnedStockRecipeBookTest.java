package calcite.wire;

import calcite.test.StandaloneSkip;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static calcite.wire.NbtCodec.*;
import static calcite.wire.PlayRecipeBookPackets.*;

public final class PinnedStockRecipeBookTest {
    private static final String REPAIR = "minecraft:repair_item", POT = "minecraft:decorated_pot";
    private static final String BREW = "minecraft:brewing/potion_awkward_blaze_powder";
    private static final String STICK = "minecraft:stick", STONE = "minecraft:stone";

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            StandaloneSkip.missing("local stock recipe catalog, aggregate packet and saved-book exports");
            return;
        }
        if (args.length != 3) throw new IllegalArgumentException("need full catalog, whole body and saved snapshots");
        var path = Path.of(args[0]);
        var stock = PinnedStockRecipeBook.load(path);
        var recipes = stock.recipes();
        equal(2107, recipes.size());
        equal(316L, recipes.stream().filter(PlayerRecipeBook.Recipe::special).count());
        equal(Files.readAllLines(path).stream().map(row -> row.split("\t",2)[0]).toList(),
                recipes.stream().map(PlayerRecipeBook.Recipe::key).toList());
        var entries = recipes.stream().flatMap(r -> r.displays().stream().map(e -> e.flags(r.notifyOnGrant(),false))).toList();
        equal(1798, entries.size());
        bytes(Files.readAllBytes(Path.of(args[1])),writeAdd(new Add(entries,false)));

        var samples = fixtures(Path.of(args[2]));
        var specialData = saved(samples,"special-only");
        var restoredSpecial = restored(stock,specialData,samples,"special-only");
        equal(true,restoredSpecial.knows(REPAIR));
        equal(true,restoredSpecial.knows(BREW));
        equal(false,restoredSpecial.knows(POT));
        equal(true,restoredSpecial.highlighted(POT));
        equal(true,restoredSpecial.highlighted(REPAIR));
        equal(new Add(List.of(),true),restoredSpecial.snapshot());
        bytes(samples.get("special-only-saved"),NbtCodec.writeNetwork(new CompoundTag(Map.of("recipeBook",restoredSpecial.pack()))));

        var mixedData = saved(samples,"mixed");
        var restoredMixed = restored(stock,mixedData,samples,"mixed");
        equal(true,restoredMixed.knows(REPAIR));
        equal(true,restoredMixed.highlighted(STONE));
        equal(false,restoredMixed.knows(STONE));
        var mixed = restoredMixed.snapshot().entries();
        equal(11,mixed.size());
        equal(1473,mixed.getFirst().displayId());
        equal(List.of(false,true,true,true,true,true,true,true,true,false,true),
                mixed.stream().map(Entry::highlighted).toList());
        bytes(samples.get("mixed-saved"),NbtCodec.writeNetwork(new CompoundTag(Map.of("recipeBook",restoredMixed.pack()))));
        restoredMixed.accept(readSeen(writeSeen(new Seen(mixed.get(4).displayId()))));
        equal(List.of(false,false,false,false,false,false,false,false,false,false,true),
                restoredMixed.snapshot().entries().stream().map(Entry::highlighted).toList());
        equal(true,restoredMixed.highlighted(STONE));
        equal(restoredMixed.snapshot(),PlayerRecipeBook.fromSaved(stock.catalog(),
                new CompoundTag(Map.of("recipeBook",restoredMixed.pack()))).orElseThrow().snapshot());
        var duplicate = player(List.of(STICK,STICK),List.of(STICK));
        equal(1,PlayerRecipeBook.fromSaved(stock.catalog(),duplicate).orElseThrow().snapshot().entries().size());

        var assertedSpecial = new PlayerRecipeBook.Catalog(
                List.of(new PlayerRecipeBook.Recipe(REPAIR,true,false,List.of())));
        equal(false,PlayerRecipeBook.fromSaved(assertedSpecial,player(List.of(REPAIR),List.of())).isPresent());
        equal(true,PlayerRecipeBook.fromSaved(stock.catalog(),player(List.of(REPAIR),List.of())).orElseThrow().knows(REPAIR));
        equal(false,PlayerRecipeBook.fromSaved(stock.catalog(),player(List.of(STICK,"minecraft:unknown_recipe"),List.of())).isPresent());
        equal(false,PlayerRecipeBook.fromSaved(stock.catalog(),player(List.of(STICK),List.of("minecraft:unknown_recipe"))).isPresent());
        equal(false,PlayerRecipeBook.fromSaved(stock.catalog(),new CompoundTag(Map.of())).isPresent());

        byte[] catalog = Files.readAllBytes(path);
        rejects(Arrays.copyOf(catalog,catalog.length-1));
        catalog[0] ^= 1;
        rejects(catalog);
        System.out.println("Pinned stock book: all 2,107 keys, 316 saved-only special entries, 1,798 displays and two exact saved snapshots");
    }

    private static Map<String,byte[]> fixtures(Path path) throws IOException {
        byte[] fixture = Files.readAllBytes(path);
        equal("87cd745607be1acad8ee458212a8850b0255a2d1ae543f6a6af00c036b75c698",
                PinnedVanillaRegistrySnapshot.sha256(fixture));
        var rows = new HashMap<String,byte[]>();
        for (String line : new String(fixture,StandardCharsets.US_ASCII).lines().toList()) {
            var fields = line.split("\t");
            rows.put(fields[0],HexFormat.of().parseHex(fields[1]));
        }
        equal(6,rows.size());
        return rows;
    }

    private static CompoundTag saved(Map<String,byte[]> samples,String label) throws IOException {
        return (CompoundTag) NbtCodec.readNetwork(samples.get(label + "-saved"));
    }

    private static PlayerRecipeBook restored(PinnedStockRecipeBook stock,CompoundTag data,Map<String,byte[]> sample,
                                            String label) throws ProtocolException {
        var book = PlayerRecipeBook.fromSaved(stock.catalog(),data).orElseThrow();
        var packets = book.initialPackets();
        bytes(sample.get(label + "-settings"),packets.getFirst());
        bytes(sample.get(label + "-add"),packets.getLast());
        return book;
    }

    private static CompoundTag player(List<String> known,List<String> highlights) {
        return new CompoundTag(Map.of("recipeBook",new CompoundTag(Map.of(
                "recipes",list(known),"toBeDisplayed",list(highlights)))));
    }

    private static ListTag list(List<String> names) {
        return new ListTag(8,names.stream().<Tag>map(StringTag::new).toList());
    }

    private static void rejects(byte[] input) throws IOException {
        try {
            PinnedStockRecipeBook.load(new ByteArrayInputStream(input));
            throw new AssertionError("modified catalog was accepted");
        } catch (ProtocolException refused) {
            if (!refused.getMessage().contains("SHA-256")) throw refused;
        }
    }

    private static void bytes(byte[] expected,byte[] observed) {
        if (!Arrays.equals(expected,observed)) throw new AssertionError("stock native body differs");
    }

    private static void equal(Object expected,Object observed) {
        if (!Objects.equals(expected,observed)) throw new AssertionError("expected " + expected + ", got " + observed);
    }
}
