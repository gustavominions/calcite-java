package calcite.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

/** Relocate old storage only inside an already private, incomplete world copy. */
final class LegacyWorldLayoutCopy {
    private LegacyWorldLayoutCopy() {}
    private static final Pattern MAP = Pattern.compile("map_([0-9]+)\\.dat");
    private static final Pattern STORAGE = Pattern.compile("command_storage_([a-z0-9_.-]+)\\.dat");

    static void relocate(Path world) throws IOException {
        // An existing new layout could contain conflicting or newer data.
        for (String name : new String[]{"dimensions", "players", "resourcepacks", "data/minecraft"})
            if (Files.exists(world.resolve(name), NOFOLLOW_LINKS))
                throw new IOException("mixed legacy and current world layout: " + name);
        var moves = new LinkedHashMap<String,String>();
        for (var dim : Map.of("", "overworld", "DIM-1", "the_nether", "DIM1", "the_end").entrySet()) {
            String prefix=dim.getKey().isEmpty()?"":dim.getKey()+"/";
            String target="dimensions/minecraft/"+dim.getValue()+"/";
            for (String kind : new String[]{"region","entities","poi"})
                moves.put(prefix+kind,target+kind);
            for (var file : Map.of("chunks.dat","chunk_tickets.dat","raids.dat","raids.dat",
                    "raids_end.dat","raids.dat","world_border.dat","world_border.dat").entrySet())
                moves.put(prefix+"data/"+file.getKey(),target+"data/minecraft/"+file.getValue());
        }
        moves.put("resources.zip","resourcepacks/resources.zip");
        moves.put("playerdata","players/data");
        moves.put("advancements","players/advancements");
        moves.put("stats","players/stats");
        moves.put("data/scoreboard.dat","data/minecraft/scoreboard.dat");
        moves.put("data/stopwatches.dat","data/minecraft/stopwatches.dat");
        moves.put("data/idcounts.dat","data/minecraft/maps/last_id.dat");
        moves.put("data/random_sequences.dat","data/minecraft/random_sequences.dat");
        Path data=world.resolve("data");
        if (Files.isDirectory(data,NOFOLLOW_LINKS)) {
            try (var entries=Files.newDirectoryStream(data)) {
                for (Path entry:entries) {
                    String name=entry.getFileName().toString();
                    var map=MAP.matcher(name);
                    var storage=STORAGE.matcher(name);
                    if (map.matches()) moves.put("data/"+name,"data/minecraft/maps/"+map.group(1)+".dat");
                    else if (storage.matches()) {
                        String namespace=storage.group(1);
                        if (namespace.equals(".") || namespace.equals(".."))
                            throw new IOException("invalid legacy storage namespace");
                        moves.put("data/"+name,"data/"+namespace+"/command_storage.dat");
                    }
                }
            }
        }
        Path generated=world.resolve("generated");
        if (Files.isDirectory(generated,NOFOLLOW_LINKS)) {
            try (var namespaces=Files.newDirectoryStream(generated)) {
                for (Path namespace:namespaces) {
                    if (!Files.isDirectory(namespace,NOFOLLOW_LINKS)) continue;
                    String name=namespace.getFileName().toString();
                    moves.put("generated/"+name+"/structures","generated/"+name+"/structure");
                }
            }
        }
        for (var move:moves.entrySet()) {
            Path source=world.resolve(move.getKey()),target=world.resolve(move.getValue());
            if (!Files.exists(source,NOFOLLOW_LINKS)) continue;
            if (Files.exists(target,NOFOLLOW_LINKS))
                throw new IOException("conflicting legacy storage: "+move.getValue());
            Files.createDirectories(target.getParent());
            Files.move(source,target,StandardCopyOption.ATOMIC_MOVE);
        }
        // Unknown files remain in the copy for inspection. Remove only empty old dimension folders.
        for (String dim:new String[]{"DIM-1","DIM1"}) {
            Path path=world.resolve(dim);
            if (Files.isDirectory(path,NOFOLLOW_LINKS)) {
                Path dataFolder=path.resolve("data");
                if (Files.isDirectory(dataFolder,NOFOLLOW_LINKS)) {
                    boolean empty;
                    try (var entries=Files.newDirectoryStream(dataFolder)) {
                        empty=!entries.iterator().hasNext();
                    }
                    if (empty) Files.delete(dataFolder);
                }
                try (var entries=Files.newDirectoryStream(path)) {
                    if (entries.iterator().hasNext()) throw new IOException("unconverted legacy dimension storage: "+dim);
                }
                Files.delete(path);
            }
        }
    }
}
