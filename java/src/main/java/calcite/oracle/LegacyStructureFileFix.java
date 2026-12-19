package calcite.oracle;

import calcite.wire.NbtCodec.*;
import calcite.world.CommandSnbtPrefix;
import calcite.world.HistoricalEraPipeline;
import calcite.world.HistoricalChunkStages;
import calcite.world.SavedStructureIndexMigration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** Pre-1493 structure starts and references, applied to captured chunks without region I/O. */
final class LegacyStructureFileFix {
    private static final int TARGET=1493, BORDER_CHUNKS=1_875_000;
    private static final Pattern REGION=Pattern.compile("r\\.(-?[0-9]{1,10})\\.(-?[0-9]{1,10})\\.mca");
    private static final List<String> REGION_FOLDERS=List.of("region","DIM-1/region","DIM1/region");
    private static final List<String> DIMENSIONS=List.of("minecraft:overworld","minecraft:the_nether","minecraft:the_end");
    private static final List<List<String>> SOURCES=List.of(
            List.of("data/Monument.dat","data/Stronghold.dat","data/Mineshaft.dat","data/Temple.dat","data/Mansion.dat"),
            List.of("data/Fortress.dat","DIM-1/data/Fortress.dat"),
            List.of("data/EndCity.dat","DIM1/data/EndCity.dat"));
    private static final Map<String,String> TEMPLE_PIECES=Map.of(
            "Iglu","Igloo","TeDP","Desert_Pyramid","TeJP","Jungle_Pyramid","TeSH","Swamp_Hut");
    private record Start(int x,int z,String id,CompoundTag data) {
        long key() { return (x & 0xffff_ffffL) | ((long) z << 32); }
        boolean reaches(int cx,int cz) { return Math.abs(x-cx)<=8 && Math.abs(z-cz)<=8; }
    }

    private LegacyStructureFileFix() {}

    static void relocateStarts(VirtualWorldLayoutOracle.Tree draft,CompoundTag level,List<String> lines) {
        var all=new ArrayList<List<Start>>();
        // Read every dimension's index before opening any region, as the native progress counter does.
        for (var sources:SOURCES) {
            var starts=new ArrayList<Start>();
            for (String source:sources) {
                var value=draft.nodes.get(source);
                if (value==null) continue;
                if (value instanceof String)
                    throw new Failure("net.minecraft.util.filefix.AbortedFileFixException: java.util.zip.ZipException: Not in GZIP format");
                if (!(value instanceof CompoundTag index)) throw outside();
                int from=WorldFolderOracle.rawInt(index.children().get("DataVersion"),-1);
                var updated=SavedStructureIndexMigration.upgrade(index,from,TARGET);
                for (Tag raw:compound(compound(updated.children().get("data")).children().get("Features")).children().values()) {
                    if (!(raw instanceof CompoundTag start)) continue;
                    int x=WorldFolderOracle.rawInt(start.children().get("ChunkX"),0);
                    int z=WorldFolderOracle.rawInt(start.children().get("ChunkZ"),0);
                    if (Math.abs((long)x)>BORDER_CHUNKS || Math.abs((long)z)>BORDER_CHUNKS || starts.size()>=256)
                        throw outside();
                    if (start.children().get("Children") instanceof ListTag children && !children.elements().isEmpty()) {
                        Tag first=compound(children.elements().getFirst()).children().get("id");
                        if (first instanceof StringTag piece && TEMPLE_PIECES.containsKey(piece.value())) {
                            var fields=new HashMap<>(start.children());
                            fields.put("id",new StringTag(TEMPLE_PIECES.get(piece.value())));
                            start=new CompoundTag(fields);
                        }
                    }
                    if (start.children().get("id") instanceof StringTag id) starts.add(new Start(x,z,id.value(),start));
                }
            }
            all.add(starts);
        }
        String generator=level.children().get("generatorName") instanceof StringTag name ? name.value() : "";
        for (int dimension=0;dimension<DIMENSIONS.size();dimension++) {
            var starts=all.get(dimension);
            if (starts.isEmpty()) continue;
            String folder=REGION_FOLDERS.get(dimension);
            String context=dimension!=0?"minecraft:noise":switch (generator) {
                case "flat" -> "minecraft:flat";
                case "debug_all_block_states" -> "minecraft:debug";
                default -> "minecraft:noise";
            };
            for (String file:draft.children(folder)) {
                String path=folder+"/"+file;
                var coords=REGION.matcher(file);
                if (!coords.matches() || !(draft.nodes.get(path) instanceof VirtualWorldLayoutOracle.RegionRows region)) continue;
                int rx;
                int rz;
                try { rx=Integer.parseInt(coords.group(1)); rz=Integer.parseInt(coords.group(2)); }
                catch (NumberFormatException invalid) { throw outside(); }
                if (Math.abs((long)rx)>BORDER_CHUNKS/32+1 || Math.abs((long)rz)>BORDER_CHUNKS/32+1) throw outside();
                var nearby=starts.stream().filter(start -> start.x()+8>=rx*32 && start.x()-8<=rx*32+31
                        && start.z()+8>=rz*32 && start.z()-8<=rz*32+31).toList();
                if (nearby.isEmpty()) continue;
                if (region.shortHeader()!=null) {
                    // Without surviving sectors there is no write and the original bytes stay in the snapshot.
                    warnHeader(region.shortHeader(),path,lines);
                    continue;
                }
                var rows=new ArrayList<Map<String,Object>>();
                for (var row:region.chunks()) {
                    int x=((Number)row.get("x")).intValue()+rx*32,z=((Number)row.get("z")).intValue()+rz*32;
                    var affecting=nearby.stream().filter(start -> start.reaches(x,z)).toList();
                    if (affecting.isEmpty()) {
                        rows.add(row);
                        continue;
                    }
                    var stream=region.raw().get((x&31)+32*(z&31));
                    CompoundTag data;
                    if (stream!=null) {
                        if (stream.invalidCodec()!=null) {
                            lines.add("ERROR Chunk ["+x+", "+z+"] has invalid chunk stream version "+stream.invalidCodec());
                            rows.add(row);
                            continue;
                        }
                        if (stream.failure()!=null) {
                            lines.add("WARN Failed to read chunk ["+x+", "+z+"]");
                            throw new Failure("java.util.concurrent.CompletionException: "+stream.failure());
                        }
                        data=stream.data();
                    } else if (row.get("snbt") instanceof String snbt) data=PostLayoutFileFixOracle.compound(snbt);
                    else throw outside();
                    CompoundTag fixed=chunk(data,affecting,x,z,DIMENSIONS.get(dimension),context,lines);
                    rows.add(Map.of("x",row.get("x"),"z",row.get("z"),"snbt",CommandSnbtPrefix.print(fixed)));
                }
                draft.nodes.put(path,new VirtualWorldLayoutOracle.RegionRows(List.copyOf(rows),null,Map.of()));
            }
        }
    }

    private static CompoundTag chunk(CompoundTag raw,List<Start> structures,int x,int z,String dimension,String generator,
                                     List<String> lines) {
        int from=WorldFolderOracle.rawInt(raw.children().get("DataVersion"),-1);

        var context=new CompoundTag(Map.of("dimension",new StringTag(dimension),"generator",new StringTag(generator)));
        var fixed=raw;
        if (from<TARGET) {
            if (!(raw.children().get("Level") instanceof CompoundTag)) {
                var reported=new HashMap<>(raw.children());
                reported.put("__context",context);
                Tag level=raw.children().get("Level");
                if (level==null) lines.add("ERROR No key Level in MapLike["+CommandSnbtPrefix.print(new CompoundTag(reported))+"]");
                else lines.add("ERROR Not a map: "+CommandSnbtPrefix.print(level));
            } else {
                var level=compound(raw.children().get("Level"));
                if (from<1343 && (hasEntries(level.children().get("Entities"))
                        || hasEntries(level.children().get("TileEntities")))) throw outside();
                LegacyChunkReadWarnings.read(level,Math.max(99,from),lines);
                try {
                    fixed=from<1343?HistoricalChunkStages.upgrade(raw,from,TARGET,dimension,generator)
                            :HistoricalEraPipeline.chunkWithItems(raw,from,TARGET,dimension,generator).data();
                } catch (IndexOutOfBoundsException | IllegalArgumentException failed) {
                    throw new Failure("java.util.concurrent.CompletionException: net.minecraft.ReportedException: Updated chunk");
                }
            }
        }
        var root=new LinkedHashMap<>(fixed.children());
        if (from<TARGET) root.put("DataVersion",new IntTag(TARGET));
        var level=new LinkedHashMap<>(compound(root.get("Level")).children());
        var old=new LinkedHashMap<>(compound(level.get("Structures")).children());
        var starts=new LinkedHashMap<>(compound(old.get("Starts")).children());
        var references=new LinkedHashMap<>(compound(old.get("References")).children());
        var near=new LinkedHashMap<String,LinkedHashSet<Long>>();
        for (var start:structures) {
            near.computeIfAbsent(start.id(),id -> new LinkedHashSet<>()).add(start.key());
            if (start.x()==x && start.z()==z) starts.put(start.id(),start.data());
        }
        near.forEach((id,ids) -> references.put(id,new LongArrayTag(ids.stream().mapToLong(Long::longValue).toArray())));
        old.put("Starts",new CompoundTag(starts));
        old.put("References",new CompoundTag(references));
        level.put("Structures",new CompoundTag(old));
        root.put("Level",new CompoundTag(level));
        return new CompoundTag(root);
    }

    private static void warnHeader(byte[] bytes,String path,List<String> lines) {
        if (bytes.length==0) return;
        if (bytes.length>=4096) throw outside();
        lines.add("WARN Region file /"+path+" has truncated header: "+bytes.length);
        for (int i=0;i*4<bytes.length;i++) {
            int entry=0;
            for (int k=0;k<4;k++) entry=entry<<8|(i*4+k<bytes.length?Byte.toUnsignedInt(bytes[i*4+k]):0);
            if (entry==0) continue;
            int sector=entry>>>8,count=entry&255;
            if (sector<2) lines.add("WARN Region file /"+path+" has invalid sector at index: "+i+"; sector "+sector+" overlaps with header");
            else if (count==0) lines.add("WARN Region file /"+path+" has an invalid sector at index: "+i+"; size has to be > 0");
            else lines.add("WARN Region file /"+path+" has an invalid sector at index: "+i+"; sector "+sector+" is out of bounds");
        }
    }

    private static boolean hasEntries(Tag field) {
        return field!=null && (!(field instanceof ListTag list) || !list.elements().isEmpty());
    }

    private static CompoundTag compound(Tag t) {
        return t instanceof CompoundTag data?data:new CompoundTag(Map.of());
    }

    static final class Failure extends RuntimeException {
        Failure(String message) { super(message); }
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the sealed pre-1493 structure and chunk stages");
    }
}
