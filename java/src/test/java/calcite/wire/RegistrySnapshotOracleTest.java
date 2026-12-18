package calcite.wire;

import calcite.wire.ConfigurationPackets.KnownPack;
import calcite.wire.ConfigurationPackets.RegistryData;
import calcite.wire.ConfigurationPackets.RegistryEntry;
import calcite.wire.ConfigurationPackets.RegistryTags;
import calcite.wire.ConfigurationPackets.TagIds;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.StringTag;
import calcite.wire.NbtCodec.Tag;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

public final class RegistrySnapshotOracleTest {
    private RegistrySnapshotOracleTest() {}

    public static void main(String[] args) throws Exception {
        String primary = PinnedVanillaRegistrySnapshot.REGISTRY_ORDER.getFirst();
        var contents = new LinkedHashMap<String,Tag>();
        // Intentionally not lexical/same insertion order as a normal Java HashMap.
        contents.put("zz",new IntTag(7));
        contents.put("a",new StringTag("value"));
        var inspected = new RegistrySnapshotOracle(synthetic(primary,new CompoundTag(contents)));

        var known = inspected.run(Map.of("op","known_packs"));
        check(known.output().get("packs").equals(List.of(List.of("minecraft","core","26.4.1")))
                && known.blobs().isEmpty(),"known-pack tuples from physical packet");
        var synchronizedList = (List<?>)inspected.run(Map.of("op","synced")).output().get("registries");
        check(synchronizedList.size()==34 && synchronizedList.getFirst().equals(Map.of("name",primary,
                "entries",List.of(List.of("minecraft:c",false),List.of("minecraft:a",false),List.of("minecraft:b",false)))),
                "registry and network ID order not sorted");
        check(inspected.run(Map.of("op","tags","registry",primary)).output().get("tags").equals(
                List.of(List.of("minecraft:x",List.of(1)),List.of("minecraft:z",List.of(2,0,1)))),
                "tag labels sorted, member IDs never reordered");
        check(inspected.run(Map.of("op","tags","registry","minecraft:unrelated")).output().get("tags").equals(List.of()),
                "unknown tags table empty");
        try {
            inspected.run(Map.of("op","contents","registry","minecraft:unrelated"));
            throw new AssertionError("unknown registry contents should not produce arbitrary or fallback data");
        } catch (IllegalArgumentException expected) {
            check(expected.getMessage().contains("no synchronized"),"unknown registry diagnostic");
        }

        var framed = inspected.run(Map.of("op","contents","registry",primary));
        check(framed.output().isEmpty() && framed.blobs().size()==1,"contents are body-only");
        var blob = framed.blobs().getFirst();
        var reader = new PacketReader(blob);
        check(reader.i32()==3,"big-endian count");
        byte[] canonical = NbtCodec.writeNetwork(new CompoundTag(contents));
        for (String expected : List.of("minecraft:c","minecraft:a","minecraft:b")) {
            String entry = new String(reader.bytes(reader.i32()),java.nio.charset.StandardCharsets.UTF_8);
            check(entry.equals(expected),"big-endian identifier length and original order");
            check(Arrays.equals(reader.bytes(canonical.length),canonical),"exact original insertion order bytes");
        }
        reader.finish();
        blob[0] = -1;
        check((new PacketReader(inspected.run(Map.of("op","contents","registry",primary)).blobs().getFirst())).i32()==3,
                "result buffer cannot change future request");
        String local = System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if (local != null) {
            var actual = RegistrySnapshotOracle.open(Path.of(local));
            var rows = (List<?>)actual.run(Map.of("op","synced")).output().get("registries");
            int count = rows.stream().mapToInt(row -> ((List<?>)((Map<?,?>)row).get("entries")).size()).sum();
            check(rows.size()==34 && count==601,"verified base export registry counts");
        }
        System.out.println("Registry oracle: actual packet parsing, stable raw NBT ranges, ID/tag/packs ordering and optional authenticated snapshot");
    }

    private static PinnedVanillaRegistrySnapshot synthetic(String first,CompoundTag data) throws Exception {
        var writer = new PacketWriter().i32(0x43524731).i32(779);
        writer.byteArray(ConfigurationPackets.writeKnownPacks(CLIENTBOUND,List.of(new KnownPack("minecraft","core","26.4.1"))),1024);
        var names = PinnedVanillaRegistrySnapshot.REGISTRY_ORDER;
        writer.i32(names.size());
        for (String registry : names) {
            List<String> ids = registry.equals(first) ? List.of("minecraft:c","minecraft:a","minecraft:b") : List.of();
            var compact = ids.stream().map(id -> new RegistryEntry(id,null)).toList();
            var complete = ids.stream().map(id -> new RegistryEntry(id,data)).toList();
            writer.byteArray(ConfigurationPackets.writeRegistry(new RegistryData(registry,compact)),8192);
            writer.byteArray(ConfigurationPackets.writeRegistry(new RegistryData(registry,complete)),8192);
        }
        var tags = new RegistryTags(first, List.of(new TagIds("minecraft:z",List.of(2,0,1)),
                new TagIds("minecraft:x",List.of(1))));
        writer.byteArray(ConfigurationPackets.writeTags(List.of(tags)),8192);
        return PinnedVanillaRegistrySnapshot.decode(writer.toByteArray());
    }

    private static void check(boolean condition,String detail) {
        if (!condition) throw new AssertionError(detail);
    }
}
