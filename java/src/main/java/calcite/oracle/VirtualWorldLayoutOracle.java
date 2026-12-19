package calcite.oracle;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.CompoundTag;
import calcite.wire.NbtCodec.IntTag;
import calcite.wire.NbtCodec.LongTag;
import calcite.wire.NbtCodec.Tag;
import calcite.world.CommandSnbtPrefix;
import calcite.world.LegacyBuffetOptions;
import calcite.world.LegacyFlatOptions;
import calcite.world.LegacyWorldSavedDataPaths;
import calcite.world.PostLayoutWorldFileFix;
import calcite.world.SavedGameRulesFileFix;

import java.util.ArrayList;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;

/** The copy-on-write layout steps on a sealed tree. Opaque files never resolve on the host. */
final class VirtualWorldLayoutOracle {
    private static final String LEVEL = "level.dat", BACKUP = "level.dat_old";
    private static final String RULES = SavedGameRulesFileFix.PATH;
    private static final String LOCK = "session.lock";
    private static final String DIMENSIONS = "dimensions/minecraft/";
    private static final List<String> STOCK = List.of("overworld","the_nether","the_end");
    private static final List<String> OLD_DIMENSIONS = List.of("","DIM-1","DIM1");
    private static final List<String> SIDECAR_ORDER = List.of(
            DIMENSIONS+"the_end/data/minecraft/ender_dragon_fight.dat",
            "players/data/00000000-0000-0000-0000-000000000000.dat",
            "data/minecraft/wandering_trader.dat","data/minecraft/custom_boss_events.dat",
            "data/minecraft/weather.dat","data/minecraft/scheduled_events.dat",
            DIMENSIONS+"overworld/data/minecraft/world_border.dat",
            DIMENSIONS+"the_nether/data/minecraft/world_border.dat",
            DIMENSIONS+"the_end/data/minecraft/world_border.dat",
            RULES,"data/minecraft/world_gen_settings.dat","data/minecraft/world_clocks.dat");
    private static final List<String> STRUCTURES = List.of(
            "Monument","Stronghold","Mineshaft","Temple","Mansion","Village","Fortress","EndCity");
    private static final List<String> DIM_DATA = List.of("chunks.dat","raids.dat","raids_end.dat","world_border.dat");
    private static final List<String> DIM_FILES = List.of("chunk_tickets.dat","raids.dat","raids.dat","world_border.dat");
    private static final List<String> REMOVE_DATA = List.of(
            "data/villages.dat","data/villages_end.dat","data/villages_nether.dat","data/advancements","data/functions");
    private static final int MAX_NBT_TEXT = 65_536;

    private VirtualWorldLayoutOracle() {}

    static Map<String,Object> run(Map<String,Object> input,List<byte[]> blobs) {
        if (!blobs.isEmpty() || !Set.of("files","dirs").containsAll(input.keySet())
                || !(input.get("files") instanceof List<?> files) || files.size()>128
                || !(input.getOrDefault("dirs",List.of()) instanceof List<?> dirs) || dirs.size()>128) throw outside();
        var original = new Tree();
        for (Object d:dirs) original.captureDirectory(path(d));
        for (Object entry:files) {
            if (!(entry instanceof Map<?,?> fields)) throw outside();
            String name=path(fields.get("path"));
            if (name.equals("filefix") || name.startsWith("filefix/")) throw outside();
            if (name.endsWith(".mca")) {
                if (fields.keySet().equals(Set.of("path","chunks")) && fields.get("chunks") instanceof List<?> chunks) {
                    var captured=CapturedRegionStreams.read(chunks);
                    original.captureFile(name,new RegionRows(captured.rows(),null,captured.raw()));
                } else {
                    var rows=InterruptedFileFixOracle.chunks(fields);
                    byte[] header=fields.get("text") instanceof String text?text.getBytes(StandardCharsets.UTF_8):null;
                    original.captureFile(name,new RegionRows(rows,header,Map.of()));
                }
            } else if (fields.keySet().equals(Set.of("path","snbt")) && fields.get("snbt") instanceof String snbt
                    && snbt.length()<=(name.equals(LEVEL) ? 1 << 20 : MAX_NBT_TEXT)) {
                original.captureFile(name,PostLayoutFileFixOracle.compound(snbt));
            } else if (fields.keySet().equals(Set.of("path","text")) && fields.get("text") instanceof String text
                    && text.length()<=MAX_NBT_TEXT) {
                original.captureFile(name,text);
            } else throw outside();
        }
        if (!(original.nodes.get(LEVEL) instanceof CompoundTag root)
                || !(root.children().get("Data") instanceof CompoundTag level)) throw outside();
        int version=WorldFolderOracle.rawInt(level.children().get("DataVersion"),-1);
        if (version<1343 || version>MinecraftProtocol.DATA_VERSION) throw outside();
        if (version>=4899) return success(original,PostLayoutWorldFileFix.stampVersion(level,0),List.of());

        var draft=new Tree(original);
        var lines=new ArrayList<String>();
        lines.add("INFO Starting upgrade for world \"world\"");
        try {
            CompoundTag finalLevel;
            if (version<1493) LegacyStructureFileFix.relocateStarts(draft,level,lines);
            if (version<4772) {
                draft.move("","resources.zip","resourcepacks/resources.zip");
                moveDimensions(draft,lines);
                draft.move("","advancements","players/advancements");
                draft.move("","playerdata","players/data");
                draft.move("","stats","players/stats");
                var planned=LegacyLevelFileFixOracle.pack(root);
                lines.addAll(planned.diagnostics());
                finalLevel=planned.plan().level();
                planned.plan().savedData().entrySet().stream()
                        .sorted(Comparator.comparingInt(e -> SIDECAR_ORDER.indexOf(e.getKey())))
                        .forEach(entry -> draft.write(entry.getKey(),entry.getValue(),lines));
                for (String path:REMOVE_DATA) draft.delete(path,lines);
                for (String structure:STRUCTURES) {
                    draft.delete("data/"+structure+".dat",lines);
                    draft.delete("data/"+structure+"_index.dat",lines);
                }
            } else finalLevel=PostLayoutWorldFileFix.stampVersion(level,0);
            if (version<4773) {
                for (String namespace:draft.folders("generated"))
                    draft.move("generated/"+namespace,"structures","structure");
            }
            var oldFields=new LinkedHashMap<>(finalLevel.children());
            oldFields.put("DataVersion",new IntTag(Math.max(version,4772)));
            var rules=SavedGameRulesFileFix.plan(new CompoundTag(oldFields),draft.nbt(RULES));
            for (String info:rules.info()) lines.add("INFO "+info);
            rules.replacement().ifPresent(tag -> draft.write(RULES,tag,lines));
            if (version>=4772) SavedLevelReadBudget.check(root);
            if (!draft.write(LEVEL,new CompoundTag(Map.of("Data",finalLevel)),lines)) throw outside();
            draft.nodes.remove(BACKUP);
            lines.addAll(PostLayoutFileFixOracle.VIRTUAL_SWAP);
            return success(draft,finalLevel,lines);
        } catch (LayoutFailure | LegacyStructureFileFix.Failure failed) {
            return failure(original,lines,failed.getMessage());
        } catch (FileFixReadFailure failed) {
            lines.addAll(failed.lines());
            return failure(original,lines,failed.getMessage());
        } catch (LegacyBuffetOptions.MalformedOptions | LegacyFlatOptions.MalformedOptions failed) {
            return failure(original,lines,failed.getMessage());
        }
    }

    private static void moveDimensions(Tree draft,List<String> lines) {
        var dimensions=new ArrayList<String>();
        if (draft.exists("dimensions") && !draft.isDir("dimensions"))
            lines.add("WARN Failed to discover dimensions, assuming default: net.minecraft.util.filefix.virtualfilesystem.exception.CowFSNotDirectoryException: /dimensions was a file, expected directory");
        for (String namespace:draft.folders("dimensions"))
            for (String dimension:draft.folders("dimensions/"+namespace))
                dimensions.add("dimensions/"+namespace+"/"+dimension);
        if (dimensions.isEmpty()) for (String dim:STOCK) dimensions.add(DIMENSIONS+dim);
        for (String dim:dimensions) {
            String data=dim+"/data";
            draft.move(data,"chunks.dat","minecraft/chunk_tickets.dat");
            draft.move(data,"raids.dat","minecraft/raids.dat");
            draft.move(data,"world_border.dat","minecraft/world_border.dat");
        }
        for (int i=0;i<STOCK.size();i++) {
            String old=join(OLD_DIMENSIONS.get(i),"data");
            String target=DIMENSIONS+STOCK.get(i)+"/data/minecraft/";
            for (int field=0;field<DIM_DATA.size();field++)
                draft.move("",old+"/"+DIM_DATA.get(field),target+DIM_FILES.get(field));
        }
        draft.delete("DIM1/data",lines);
        draft.delete("DIM-1/data",lines);
        for (String name:List.of("scoreboard.dat","stopwatches.dat")) draft.move("data",name,"minecraft/"+name);
        for (String name:draft.children("data")) {
            if (!name.startsWith("command_storage_")) continue;
            LegacyWorldSavedDataPaths.destination("data/"+name)
                    .ifPresent(path -> draft.move("data",name,path.substring(5)));
        }
        draft.move("data","idcounts.dat","minecraft/maps/last_id.dat");
        for (String name:draft.children("data")) {
            if (!name.startsWith("map_")) continue;
            LegacyWorldSavedDataPaths.destination("data/"+name)
                    .ifPresent(path -> draft.move("data",name,path.substring(5)));
        }
        draft.move("data","random_sequences.dat","minecraft/random_sequences.dat");
        for (int i=0;i<STOCK.size();i++)
            for (String folder:List.of("region","entities","poi")) {
                draft.move("",OLD_DIMENSIONS.get(i)+"/"+folder,DIMENSIONS+STOCK.get(i)+"/"+folder);
            }
        draft.delete("DIM-1",lines);
        draft.delete("DIM1",lines);
    }

    private static Map<String,Object> success(Tree tree,CompoundTag level,List<String> lines) {
        return Map.of("level",CommandSnbtPrefix.print(level),"lines",List.copyOf(lines),"tree",tree.transcript());
    }

    private static Map<String,Object> failure(Tree tree,List<String> lines,String problem) {
        return Map.of("threw",problem,"lines",List.copyOf(lines),"tree",tree.transcript());
    }

    private static String path(Object raw) {
        if (!(raw instanceof String path) || path.length()>512 || !path.matches("[a-zA-Z0-9_./ -]+")) throw outside();
        for (String part:path.split("/",-1))
            if (part.isEmpty() || part.equals(".") || part.equals("..")) throw outside();
        return path;
    }

    private static String join(String root,String path) {
        if (path.startsWith("/")) return path.substring(1);
        return root.isEmpty()?path:root+"/"+path;
    }

    private static String parent(String path) {
        int slash=path.lastIndexOf('/');
        return slash<0?"":path.substring(0,slash);
    }

    record RegionRows(List<Map<String,Object>> chunks,byte[] shortHeader,Map<Integer,CapturedRegionStreams.Raw> raw) {}

    static final class Tree {
        private enum Dir { NODE }
        final TreeMap<String,Object> nodes;
        Tree() { nodes=new TreeMap<>(); }
        Tree(Tree snapshot) { nodes=new TreeMap<>(snapshot.nodes); }

        boolean isDir(String path) { return nodes.get(path)==Dir.NODE; }
        boolean exists(String path) { return nodes.containsKey(path); }
        Optional<CompoundTag> nbt(String path) {
            return nodes.get(path) instanceof CompoundTag nbt?Optional.of(nbt):Optional.empty();
        }

        void captureDirectory(String path) {
            if (!mkdirs(path)) throw outside();
        }

        void captureFile(String path,Object value) {
            if (!mkdirs(parent(path)) || nodes.putIfAbsent(path,value)!=null) throw outside();
        }

        boolean mkdirs(String path) {
            if (path.isEmpty() || isDir(path)) return true;
            if (exists(path) || !mkdirs(parent(path))) return false;
            nodes.put(path,Dir.NODE);
            return true;
        }

        List<String> children(String path) {
            var children=new HashMap<String,Boolean>();
            String prefix=path+"/";
            for (String entry:nodes.keySet()) {
                if (!entry.startsWith(prefix)) continue;
                String name=entry.substring(prefix.length());
                if (!name.contains("/")) children.put(name,Boolean.TRUE);
            }
            return List.copyOf(children.keySet());
        }

        List<String> folders(String path) {
            return children(path).stream().filter(name -> isDir(path+"/"+name)).toList();
        }

        void move(String base,String from,String to) {
            String source=join(base,from),target=join(base,to);
            if (!exists(source)) return;
            if (exists(target)) throw new LayoutFailure("java.nio.file.FileAlreadyExistsException: Cannot move file from "
                    +from+" to "+to+": Target already exists");
            if (!mkdirs(parent(target))) throw new LayoutFailure("java.nio.file.FileAlreadyExistsException: /"+parent(target));
            var subtree=new ArrayList<>(nodes.keySet().stream().filter(p -> p.equals(source)||p.startsWith(source+"/")).toList());
            for (String key:subtree) nodes.put(target+key.substring(source.length()),nodes.remove(key));
        }

        void delete(String path,List<String> lines) {
            if (isDir(path)) {
                var left=children(path);
                if (left.equals(List.of(".DS_Store"))) {
                    nodes.remove(path+"/.DS_Store");
                    left=List.of();
                }
                if (!left.isEmpty()) {
                    lines.add("WARN Failed to delete directory '/"+path+"', as it's not empty. Content: "
                            +left.stream().map(name -> "/"+path+"/"+name).toList());
                    return;
                }
            }
            nodes.remove(path);
        }

        boolean write(String path,CompoundTag value,List<String> lines) {
            if (!mkdirs(parent(path)) || isDir(path)) {
                lines.add("ERROR Failed to write to /"+path);
                return false;
            }
            nodes.put(path,value);
            return true;
        }

        List<Map<String,Object>> transcript() {
            var all=new TreeMap<>(nodes);
            all.put("",Dir.NODE);
            all.put(LOCK,"☃");
            var rows=new ArrayList<Map<String,Object>>();
            all.forEach((path,body) -> {
                String shown=path.isEmpty()?"world":"world/"+path;
                if (body==Dir.NODE) rows.add(Map.of("path",shown,"dir",true));
                else if (body instanceof RegionRows region) rows.add(Map.of("path",shown,"chunks",region.chunks()));
                else if (body instanceof CompoundTag file) {
                    if (path.equals(LEVEL) && file.children().get("Data") instanceof CompoundTag level
                            && level.children().containsKey("LastPlayed")) {
                        var fields=new LinkedHashMap<>(level.children());
                        fields.put("LastPlayed",new LongTag(0));
                        var root=new LinkedHashMap<>(file.children());
                        root.put("Data",new CompoundTag(fields));
                        file=new CompoundTag(root);
                    }
                    rows.add(Map.of("path",shown,"snbt",CommandSnbtPrefix.print(file)));
                } else rows.add(Map.of("path",shown,"text",body));
            });
            return List.copyOf(rows);
        }
    }

    private static final class LayoutFailure extends RuntimeException {
        LayoutFailure(String reason) {
            super("net.minecraft.util.filefix.AbortedFileFixException: "+reason);
        }
    }

    private static UnsupportedOperationException outside() {
        return new UnsupportedOperationException("outside the sealed stock file layout migration");
    }
}
