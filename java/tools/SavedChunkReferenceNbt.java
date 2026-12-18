package calcite.world;

import calcite.wire.NbtCodec.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;

/** Read/compare the known disk fields before and after the actual vanilla/native chunk NBT probes. */
public final class SavedChunkReferenceNbt {
    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("snbt")) {
            var original = ChunkNbtDocument.read(Files.readAllBytes(Path.of(args[1])));
            System.out.println(SnbtText.render(value(original.tag())));
        } else if (args.length == 3 && args[0].equals("compare")) {
            var original = ChunkNbtDocument.read(Files.readAllBytes(Path.of(args[1])));
            var reference = ChunkNbtDocument.read(Files.readAllBytes(Path.of(args[2])));
            compare(original,reference);
            System.out.println("reference retained saved semantics for "+original.position());
        } else throw new IllegalArgumentException("usage: snbt FILE | compare ORIGINAL PROBE_NBT");
    }

    private static void compare(ChunkNbtDocument original, ChunkNbtDocument reference) {
        var registry=VanillaWorldRegistries.v26_4_1();
        for (String k : List.of("xPos","yPos","zPos","status","DataVersion","LastUpdate","InhabitedTime","isLightOn","block_entities"))
            equal(original.tag().children().get(k),reference.tag().children().get(k),k);
        for (int y=-5; y<=-1; y++) {
            var before=original.section(y).orElseGet(() -> ChunkSectionNbt.create(0));
            var after=reference.section(y).orElseGet(() -> ChunkSectionNbt.create(0));
            for (boolean sky : new boolean[]{true,false}) equal(
                    before.light(sky).map(NibbleLayer::toBytes).map(ByteArrayTag::new).orElse(null),
                    after.light(sky).map(NibbleLayer::toBytes).map(ByteArrayTag::new).orElse(null),
                    "sky="+sky+" y="+y);
            if (y < -4 || y > -2) continue;
            for (var kind : List.of(RuntimePalette.Kind.BLOCK_STATES,RuntimePalette.Kind.BIOMES)) {
                var names=kind==RuntimePalette.Kind.BLOCK_STATES?registry.blockStates():registry.biomes();
                var expected=before.palette(kind,names).orElse(null);
                var actual=after.palette(kind,names).orElse(null);
                int defaultValue=kind==RuntimePalette.Kind.BLOCK_STATES?0:42;
                for (int i=0; i<4096; i++) equal(expected==null?defaultValue:expected.get(i),
                        actual==null?defaultValue:actual.get(i),"palette kind="+kind+" y="+y+" at "+i);
            }
        }
        var heightsBefore=(CompoundTag)original.tag().children().get("Heightmaps");
        var heightsAfter=(CompoundTag)reference.tag().children().get("Heightmaps");
        for (var e : heightsBefore.children().entrySet()) equal(e.getValue(),heightsAfter.children().get(e.getKey()),e.getKey());
    }

    private static void equal(Object expected,Object actual,String label) {
        if (!Objects.equals(expected,actual)) throw new AssertionError("saved reference changed "+label);
    }

    private static SnbtText.Value value(Tag tag) {
        return switch (tag) {
            case End ignored -> throw new IllegalArgumentException("end is not SNBT a value");
            case ByteTag v -> new SnbtText.Number(v.value(),'b');
            case ShortTag v -> new SnbtText.Number(v.value(),'s');
            case IntTag v -> new SnbtText.Number(v.value(),'i');
            case LongTag v -> new SnbtText.Number(v.value(),'l');
            case FloatTag v -> new SnbtText.Number(v.value(),'f');
            case DoubleTag v -> new SnbtText.Number(v.value(),'d');
            case StringTag v -> new SnbtText.Text(v.value());
            case ListTag v -> new SnbtText.Sequence(v.elements().stream().map(SavedChunkReferenceNbt::value).toList(),(char)0);
            case CompoundTag v -> {
                var result=new LinkedHashMap<String,SnbtText.Value>();
                v.children().forEach((k,n) -> result.put(k,value(n)));
                yield new SnbtText.Compound(result);
            }
            case ByteArrayTag v -> {
                var result=new ArrayList<SnbtText.Value>();
                for (byte b : v.value()) result.add(new SnbtText.Number(b,'b'));
                yield new SnbtText.Sequence(result,'b');
            }
            case IntArrayTag v -> {
                var result=new ArrayList<SnbtText.Value>();
                for (int i : v.value()) result.add(new SnbtText.Number(i,'i'));
                yield new SnbtText.Sequence(result,'i');
            }
            case LongArrayTag v -> {
                var result=new ArrayList<SnbtText.Value>();
                for (long i : v.value()) result.add(new SnbtText.Number(i,'l'));
                yield new SnbtText.Sequence(result,'l');
            }
        };
    }
}
