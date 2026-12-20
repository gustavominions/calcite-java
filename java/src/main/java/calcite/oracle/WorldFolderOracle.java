package calcite.oracle;

// Detached harness for pinned MIT Calcite rig/world_folder.calx and storage/world.calx.
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.data.JsonReader;
import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec;
import calcite.wire.NbtCodec.*;
import calcite.wire.PacketReader;
import java.util.HashMap;
import calcite.world.SymlinkAllowList;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * World-folder save compatibility oracle. Every fixture filesystem entry is an in-memory record.
 * Link strings never open a host path. The only Path operations here are lexical normalization and
 * matching by the pinned allowlist parser; the active engine and its stricter storage are unchanged.
 */
final class WorldFolderOracle {
    private static final String PREFIX="/virtual-world-folder/";
    private static final String LOCK="world/session.lock";
    private static final String LEVEL="world/level.dat", OLD="world/level.dat_old";
    private static final String TIME="2000-01-01_00-00-00";
    private static final byte[] SNOWMAN="☃".getBytes(StandardCharsets.UTF_8);
    private static final int MAX=16<<20;
    private static final Pattern CORRUPT=Pattern.compile("_corrupted_[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2}");
    private static final Pattern RANDOM_LEVEL=Pattern.compile("level[0-9]+\\.dat");
    private static final CompoundTag EMPTY=new CompoundTag(Map.of());

    private sealed interface Entry permits Directory, Regular, Link {}
    private enum Directory implements Entry { INSTANCE }
    private record Regular(byte[] bytes) implements Entry {}
    private record Link(String target) implements Entry {}
    private record Line(int level,String text) {}

    private static final Pattern WINDOWS_DEVICE=Pattern.compile(
            "(?i:(?:CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9]) *(?:\\..*)?)");
    private static final Pattern PORTABLE_PART=Pattern.compile("[A-Za-z0-9_. -]+");

    private final Map<String,Entry> entries;
    private final List<Line> lines=new ArrayList<>();
    private final ByteArrayOutputStream sink=new ByteArrayOutputStream();
    private final DataOutputStream out=new DataOutputStream(sink);
    private boolean open;
    private CompoundTag level;
    private int step;
    private final boolean linux;

    private WorldFolderOracle(boolean linux) {
        this.linux=linux;
        entries=linux?new LinkedHashMap<>():new TreeMap<>((a,b) -> {
            int order=a.compareToIgnoreCase(b);
            if(order==0 && !a.equals(b)) throw new UnsupportedOperationException("ambiguous Windows path spelling");
            return order;
        });
        entries.put("",Directory.INSTANCE);
    }

    static byte[] run(Map<String,Object> input,List<byte[]> blobs) throws IOException {
        return run(input,blobs,"Linux".equalsIgnoreCase(System.getProperty("os.name")));
    }

    static byte[] run(Map<String,Object> input,List<byte[]> blobs,boolean linux) throws IOException {
        if (!(input.get("ops") instanceof List<?> ops)) throw new IllegalArgumentException("`ops` must be an array");
        if(ops.size()>4096) throw new UnsupportedOperationException("world_folder operation limit");
        var instance=new WorldFolderOracle(linux);
        for(int i=0;i<ops.size();i++) {
            instance.step=i;
            instance.lines.clear();
            if (!(ops.get(i) instanceof List<?> op) || op.isEmpty() || !(op.getFirst() instanceof String name))
                throw instance.error("must be a non-empty array named by a string");
            instance.apply(name,op,blobs);
            if(instance.sink.size()>MAX || instance.entries.size()>8192) throw new UnsupportedOperationException("world_folder transcript exceeds limit");
        }
        return instance.sink.toByteArray();
    }

    private void apply(String name,List<?> op,List<byte[]> blobs) throws IOException {
        switch(name) {
            case "put" -> { count(op,2); put("world/"+inside(op,false),blob(op,blobs,2)); }
            case "dir" -> { count(op,1); mkdir("world/"+inside(op,false)); }
            case "allow" -> { count(op,1); put("allowed_symlinks.txt",replaceMarker(blob(op,blobs,1))); }
            case "link" -> {
                if(!linux) throw new UnsupportedOperationException("world_folder link semantics require Linux");
                count(op,2);
                String path=inside(op,true);
                String target=text(op,2,"target").replace("<folder>",PREFIX);
                if(target.isEmpty()) throw error("a link needs a target");
                String dest=path.isEmpty()?"world":normalize("world/"+path);
                if(!mkdir(parent(dest)) || entries.containsKey(dest)) throw new IOException("exists");
                entries.put(dest,new Link(target));
            }
            case "open" -> { count(op,0); open(); return; }
            case "has" -> {
                count(op,0); requireOpen(); writeLines();
                out.writeBoolean(follow(LEVEL)!=null || follow(OLD)!=null); return;
            }
            case "load" -> {
                count(op,0); requireOpen(); loadLevel(); writeLines();
                out.writeBoolean(level!=null);
                if(level!=null) bytes(NbtCodec.writeNamed(new Named("",level)));
                return;
            }
            case "check" -> {
                count(op,0); requireOpen();
                if(level==null) throw error("nothing was loaded");
                int version=rawInt(level.children().get("version"),0);
                writeLines();
                if(version==19132) out.writeByte(1);
                else if(version!=19133) {
                    out.writeByte(0);
                    message("net.minecraft.nbt.NbtFormatException: Unknown data version: "+Integer.toHexString(version));
                } else if(level.children().get("Version") instanceof CompoundTag v &&
                        v.children().get("Series") instanceof StringTag s && !s.value().equals("main")) out.writeByte(2);
                else {
                    out.writeByte(3);
                    out.writeInt(rawInt(level.children().get("DataVersion"),-1));
                }
                return;
            }
            case "save" -> {
                count(op,0); requireOpen();
                if(level==null) throw error("nothing was loaded");
                String temporary="world/level0.dat";
                int n=0;
                while(entries.containsKey(temporary)) temporary="world/level"+(++n)+".dat";
                entries.put(temporary,new Regular(gzip(NbtCodec.writeNamed(new Named("",new CompoundTag(Map.of("Data",level)))))));
                replaceLevel(LEVEL,temporary,OLD,false);
            }
            case "close" -> {
                count(op,0); requireOpen(); open=false; writeLines();
                closeListing(); return;
            }
            case "progress_load" -> {
                count(op,2); requireOpen();
                boolean stats=stats(op);
                String file=progressPath(stats,op);
                Entry stored=follow(file);
                if(!(stored instanceof Regular regular)) { writeLines();out.writeByte(0);return; }
                Object value;
                try { value=WorldFolderProgress.decode(regular.bytes); }
                catch(WorldFolderProgress.TextFailure e) {
                    warn(2,stats?"Couldn't parse statistics file "+file : e.syntax()?
                            "Couldn't parse player advancements in "+file:"Couldn't access player advancements in "+file);
                    writeLines();out.writeByte(0);return;
                }
                writeLines();out.writeByte(1);message(WorldFolderProgress.encode(value,false));
                Integer version=WorldFolderProgress.version(value);
                out.writeBoolean(version!=null);
                if(version!=null) out.writeInt(version);
                return;
            }
            case "progress_save" -> {
                count(op,3); requireOpen();
                boolean stats=stats(op); String file=progressPath(stats,op);
                Object value=WorldFolderProgress.decode(blob(op,blobs,3));
                if(!(value instanceof Map<?,?> map)) throw error("its blob isn't a JSON object");
                var root=new LinkedHashMap<String,Object>();
                if(stats) root.put("stats",map);
                else for(var e:map.entrySet()) root.put((String)e.getKey(),e.getValue());
                root.put("DataVersion",new JsonReader.NumberToken(Integer.toString(MinecraftProtocol.DATA_VERSION)));
                if(!tryPut(file,WorldFolderProgress.encode(root,true).getBytes(StandardCharsets.UTF_8)))
                    warn(2,stats?"Couldn't save stats to "+file:"Couldn't save player advancements to "+file);
            }
            case "stats_locate" -> {
                count(op,2); requireOpen();
                String uuid=uuid(op,1).toString(), player=text(op,2,"name");
                String file="world/players/stats/"+uuid+".json";
                String legacy=player+".json", old="world/players/stats/"+legacy;
                if(follow(file)==null && legacy.matches("[a-z0-9._-]+") && follow(old) instanceof Regular) {
                    if(entries.containsKey(file)) {
                        warn(1,"Failed to copy file "+legacy+" to "+file);
                        file=old;
                    } else entries.put(file,entries.remove(old));
                }
                writeLines();message(file);return;
            }
            case "saved_load" -> {
                count(op,2);requireOpen();
                String dimension=dimensionFolder(text(op,1,"folder"));
                String id=identifier(text(op,2,"ID"));
                CompoundTag saved=null;
                try {
                    String file=savedPath(dimension,id);
                    Entry value=follow(file);
                    if(value==Directory.INSTANCE) throw new IOException("cannot read saved directory");
                    if(value instanceof Regular r) {
                        saved=readCompound(r.bytes,isGzip(r.bytes));
                        if(saved==null) throw new IOException("not saved NBT");
                        var upgraded=WorldFolderSavedData.upgrade(id,saved);
                        for(String warning:upgraded.warnings()) warn(1,warning);
                        saved=upgraded.data();
                    }
                } catch(IOException failure) {
                    warn(2,"Error loading saved data: SavedDataType["+id+"]");
                }
                writeLines();
                if(saved==null) out.writeByte(0);
                else if(saved.children().get("data")==null) out.writeByte(2);
                else { out.writeByte(1);bytes(NbtCodec.writeNetwork(saved.children().get("data"))); }
                return;
            }
            case "saved_save" -> {
                count(op,3);requireOpen();
                String dimension=dimensionFolder(text(op,1,"folder"));
                String id=identifier(text(op,2,"ID"));
                Tag data=ordered(NbtCodec.readNetwork(new PacketReader(blob(op,blobs,3)),NbtCodec.DEFAULT_LIMITS));
                String file;
                try { file=savedPath(dimension,id); }
                catch(IOException displaced) {
                    writeLines();out.writeByte(1);message(displaced.getMessage());return;
                }
                var payload=new HashMap<String,Tag>();
                payload.put("data",data);
                payload.put("DataVersion",new IntTag(MinecraftProtocol.DATA_VERSION));
                if(!tryPut(file,gzip(NbtCodec.writeNamed(new Named("",new CompoundTag(payload))))))
                    warn(2,"Could not save data to "+file.substring(file.lastIndexOf('/')+1));
                writeLines();out.writeByte(0);
                return;
            }
            case "player_load" -> {
                count(op,2);requireOpen();
                UUID id=uuid(op,1);
                String playerName=text(op,2,"name");
                mkdir("world/players/data");
                String path="world/players/data/"+id;
                CompoundTag current=playerFile(path+".dat",playerName);
                if(current==null) {
                    if(follow(path+".dat") instanceof Regular file) {
                        String copy=path+"_corrupted_"+TIME+".dat";
                        if(entries.get(copy)==Directory.INSTANCE) delete(copy);
                        if(!tryPut(copy,file.bytes)) warn(1,"Failed to copy the player.dat file for "+playerName);
                    }
                    current=playerFile(path+".dat_old",playerName);
                }
                WorldFolderPlayers.Upgrade upgraded=WorldFolderPlayers.upgrade(current);
                for(String problem:upgraded.warnings()) warn(1,problem);
                if(upgraded.logged()!=null) warn(2,upgraded.logged());
                writeLines();
                if(upgraded.thrown()!=null) { out.writeByte(2);message(upgraded.thrown()); }
                else if(upgraded.data()==null) out.writeByte(0);
                else { out.writeByte(1);bytes(NbtCodec.writeNamed(new Named("",upgraded.data()))); }
                return;
            }
            default -> throw error("no operation `"+name+"`");
        }
        writeLines();
    }

    private void open() throws IOException {
        if(open) throw error("the folder is open already");
        byte[] policy=entries.get("allowed_symlinks.txt") instanceof Regular r?r.bytes:null;
        var allow=SymlinkAllowList.load(policy);
        allow.errors().forEach(s -> warn(2,s));
        String logical="world", checked=logical;
        Entry root=entries.get(logical);
        if(root instanceof Link link) {
            checked=absoluteTarget(link.target);
            if(checked==null || entries.get(checked)==null) {
                rejected("java.nio.file.NoSuchFileException: "+link.target);
                return;
            }
            if(entries.get(checked) instanceof Regular) {
                rejected("java.nio.file.FileAlreadyExistsException: "+checked);
                return;
            }
        }
        var forbidden=new ArrayList<String>();
        for(var e:entries.entrySet()) {
            if(e.getValue() instanceof Link link && descendant(e.getKey(),checked)) {
                var match=allow.list().matches(Path.of(link.target));
                match.errors().forEach(error -> warn(2,error));
                if(!match.allowed()) forbidden.add((checked.isEmpty()?"./":"")+e.getKey()+"->"+link.target);
            }
        }
        if(!forbidden.isEmpty()) {
            rejected("net.minecraft.world.level.validation.ContentValidationException: Failed to validate '"+
                    (checked.isEmpty()?".":checked)+"'. Found forbidden symlinks: "+String.join(", ",forbidden));
            return;
        }
        if(!mkdir(checked)) { rejected("java.io.IOException: Path "+logical+" is not a directory");return; }
        String lock=checked.isEmpty()?"session.lock":checked+"/session.lock";
        Entry existing=entries.get(lock);
        if(existing==Directory.INSTANCE) {
            if(!linux) throw new UnsupportedOperationException("world_folder directory lock diagnostic requires Linux");
            rejected("java.nio.file.FileSystemException: "+LOCK+": Is a directory");return;
        }
        byte[] previous=existing instanceof Regular r?r.bytes:null;
        byte[] bytes=previous!=null&&previous.length>SNOWMAN.length?previous.clone():SNOWMAN.clone();
        System.arraycopy(SNOWMAN,0,bytes,0,SNOWMAN.length);
        entries.put(lock,new Regular(bytes));
        open=true;writeLines();out.writeByte(1);
    }

    private void rejected(String reason) throws IOException {
        writeLines();out.writeByte(0);message(normalMessage(reason));
    }

    private void loadLevel() throws IOException {
        level=decodeLevel(follow(LEVEL));
        if(level!=null) return;
        warn(1,"Failed to load world data from "+LEVEL);
        warn(0,"Attempting to use fallback "+OLD);
        level=decodeLevel(follow(OLD));
        if(level!=null) replaceLevel(LEVEL,OLD,LEVEL+"_corrupted_"+TIME,true);
    }

    private boolean replaceLevel(String target,String replacement,String backup,boolean neverRollback) {
        if(follow(target)!=null && !retry("create backup "+backup,List.of(
                new FileStep("delete old "+backup,() -> delete(backup),1,"Failed to delete"),
                new FileStep("rename "+target+" to "+backup,() -> rename(target,backup),2,"Failed to rename"),
                new FileStep("verify that "+backup+" is present",() -> follow(backup) instanceof Regular,0,null)))) return false;
        if(!retry("remove old "+target,List.of(new FileStep("delete old "+target,() -> delete(target),1,"Failed to delete"),
                new FileStep("verify that "+target+" is deleted",() -> follow(target)==null,0,null)))) return false;
        if(!moveLevel("replace "+target+" with "+replacement,replacement,target) && !neverRollback) {
            moveLevel("restore "+target+" from "+backup,backup,target);
            return false;
        }
        return true;
    }
    private boolean moveLevel(String operation,String from,String to) {
        return retry(operation,List.of(new FileStep("rename "+from+" to "+to,() -> rename(from,to),2,"Failed to rename"),
                new FileStep("verify that "+to+" is present",() -> follow(to) instanceof Regular,0,null)));
    }
    private record FileStep(String description,java.util.function.BooleanSupplier operation,int severity,String problem) {}
    private boolean retry(String description,List<FileStep> steps) {
        for(int attempt=0;attempt<10;attempt++) {
            boolean complete=true;
            for(FileStep step:steps) if(!step.operation.getAsBoolean()) {
                if(step.problem!=null) warn(step.severity,step.problem);
                warn(1,"Failed to execute "+step.description);complete=false;break;
            }
            if(complete) return true;
            warn(2,"Failed to "+description+", retrying "+attempt+"/10");
        }
        warn(2,"Failed to "+description+", aborting, progress might be lost");
        return false;
    }
    private boolean delete(String key) {
        if(entries.get(key)==Directory.INSTANCE && entries.keySet().stream().anyMatch(e -> descendant(e,key))) return false;
        entries.remove(key);return true;
    }
    private boolean rename(String from,String to) {
        if(!entries.containsKey(from) || entries.containsKey(to)) return false;
        var copied=new LinkedHashMap<String,Entry>();
        for(String key:List.copyOf(entries.keySet()))
            if(key.equals(from) || descendant(key,from)) copied.put(to+key.substring(from.length()),entries.remove(key));
        entries.putAll(copied);return true;
    }

    private CompoundTag playerFile(String path,String name) throws IOException {
        if(!(follow(path) instanceof Regular r)) return null;
        CompoundTag data=readCompound(r.bytes,true);
        if(data==null) warn(1,"Failed to load player data for "+name);
        return data;
    }

    private static CompoundTag decodeLevel(Entry entry) throws IOException {
        if(!(entry instanceof Regular r)) return null;
        CompoundTag root=readCompound(r.bytes,true);
        return root==null?null:root.children().get("Data") instanceof CompoundTag data?data:EMPTY;
    }

    private static CompoundTag readCompound(byte[] bytes,boolean gzipped) throws IOException {
        try {
            byte[] decoded=gzipped?unzipPrefix(bytes):bytes;
            var tag=ordered(NbtCodec.readNamedPrefix(new PacketReader(decoded),NbtCodec.DEFAULT_LIMITS).tag());
            return tag instanceof CompoundTag root?root:null;
        } catch(IOException|IllegalArgumentException invalid) { return null; }
    }

    private static String identifier(String name) {
        int at=name.indexOf(':');
        String domain=at<=0?"minecraft":name.substring(0,at);
        String path=at<0?name:name.substring(at+1);
        if(domain.equals("..") || !domain.matches("[a-z0-9_.-]+") || !path.matches("[a-z0-9_./-]*"))
            throw new IllegalArgumentException("the ID isn't one");
        return domain+":"+path;
    }

    private static String dimensionFolder(String dimension) {
        return dimension.isEmpty()?"world/data":"world/dimensions/"+identifier(dimension).replace(':','/')+"/data";
    }
    private static String savedPath(String folder,String id) throws IOException {
        String raw=folder+"/"+id.replace(':','/')+".dat";
        String normal=normalize(raw);
        String root=normalize(folder);
        if(!root.startsWith("world/") || !normal.startsWith(root+"/"))
            throw new IOException("java.lang.IllegalStateException: Identifier "+(char)34+id+".dat"+(char)34
                    +" tried to access path "+(char)34+normal+(char)34+" from root "+(char)34+root+(char)34);
        return normal;
    }

    private void closeListing() throws IOException {
        var sorted=new TreeMap<String,Entry>();
        if(!(entries.get("world") instanceof Link))
            for(var e:entries.entrySet())
                if(e.getKey().startsWith("world/")) sorted.put(normalMessage(e.getKey().substring(6)),e.getValue());
        out.writeInt(sorted.size());
        for(var e:sorted.entrySet()) {
            message(e.getKey());
            Entry entry=e.getValue();
            if(entry instanceof Link link) entry=resolve(link,"world/"+e.getKey(),0);
            if(entry==Directory.INSTANCE) out.writeByte(1);
            else if(entry instanceof Regular blob) {
                byte[] data=blob.bytes;
                boolean gzip=false;
                if(isGzip(data)) try { data=unzip(data);gzip=true; } catch(IOException ignored) { /* keep raw bytes */ }
                out.writeByte(gzip?2:0);bytes(data);
            } else throw new IOException("not found");
        }
    }

    private boolean tryPut(String at,byte[] bytes) {
        String key=treeKey(at);
        if(!mkdir(parent(key)) || entries.get(key)==Directory.INSTANCE || entries.get(key) instanceof Link) return false;
        entries.put(key,new Regular(bytes));return true;
    }
    private void put(String at,byte[] bytes) throws IOException {
        if(!tryPut(at,bytes)) throw new IOException("bad path");
    }
    private boolean mkdir(String at) {
        String key=treeKey(at);
        for(String piece : key.isEmpty()?new String[0]:key.split("/")) {
            if(piece.isEmpty()) throw new IllegalArgumentException("invalid virtual folder");
        }
        if(key.isEmpty()) return true;
        return mkdir(parent(key)) && entries.computeIfAbsent(key,p -> Directory.INSTANCE)==Directory.INSTANCE;
    }
    private Entry follow(String at) { return follow(at,0); }
    private Entry follow(String at,int depth) {
        if(depth>16) return null;
        String normal=treeKey(at);
        Entry stored=entries.get(normal);
        if(stored instanceof Link link) return resolve(link,normal,depth+1);
        if(stored!=null) return stored;
        int separator=normal.indexOf('/');
        while(separator>=0) {
            String ancestor=normal.substring(0,separator);
            if(entries.get(ancestor) instanceof Link link) {
                String target=target(link,ancestor);
                if(target==null) return null;
                return follow((target.isEmpty()?"":target+"/")+normal.substring(separator+1),depth+1);
            }
            separator=normal.indexOf('/',separator+1);
        }
        return null;
    }
    private Entry resolve(Link link,String linkPath,int depth) {
        String target=target(link,linkPath);
        return target==null?null:follow(target,depth+1);
    }
    private static String target(Link link,String linkPath) {
        if(link.target.startsWith("/")) return absoluteTarget(link.target);
        String base=parent(linkPath);
        return internal((base.isEmpty()?"":base+"/")+link.target);
    }
    private static String absoluteTarget(String raw) {
        return raw.startsWith(PREFIX)?internal(raw.substring(PREFIX.length())):null;
    }
    private static String internal(String raw) {
        String normalized=normalize(raw);
        return normalized.equals("..") || normalized.startsWith("../") || normalized.startsWith("/")
                ? null:normalized;
    }
    private String treeKey(String path) {
        if(!linux) {
            if(path.length()>512) throw new UnsupportedOperationException("Windows fixture path too long");
            for(String part:path.split("/")) {
                if(part.isEmpty() || part.equals(".") || part.equals("..")) continue;
                if(part.length()>255 || part.endsWith(".") || part.endsWith(" ")
                        || !PORTABLE_PART.matcher(part).matches() || WINDOWS_DEVICE.matcher(part).matches())
                    throw new UnsupportedOperationException("outside portable Windows path namespace");
            }
        }
        return normalize(path);
    }
    private static String normalize(String name) {
        // transcript keys and path components use '/', independent of the host filesystem.
        return Path.of(name).normalize().toString().replace(File.separatorChar,'/');
    }
    private static String parent(String key) {
        int n=key.lastIndexOf('/');
        return n<0?"":key.substring(0,n);
    }
    private static boolean descendant(String entry,String root) {
        return root.isEmpty()?!entry.isEmpty():entry.startsWith(root+"/");
    }

    private void warn(int level,String text) { lines.add(new Line(level,text)); }
    private void writeLines() throws IOException {
        out.writeInt(lines.size());
        for(Line line:lines) { out.writeByte(line.level);message(normalMessage(line.text)); }
    }
    private void message(String text) throws IOException { bytes(text.getBytes(StandardCharsets.UTF_8)); }
    private void bytes(byte[] data) throws IOException { out.writeInt(data.length);out.write(data); }
    private static String normalMessage(String message) {
        return RANDOM_LEVEL.matcher(CORRUPT.matcher(message.replace(PREFIX,"").replace(File.separatorChar,'/'))
                .replaceAll("_corrupted_<time>")).replaceAll("level<n>.dat");
    }
    private static byte[] replaceMarker(byte[] source) {
        return new String(source,StandardCharsets.ISO_8859_1).replace("<folder>",PREFIX).getBytes(StandardCharsets.ISO_8859_1);
    }
    private static boolean isGzip(byte[] raw) { return raw.length>1 && raw[0]==31 && raw[1]==(byte)139; }
    private static byte[] unzip(byte[] stored) throws IOException {
        try(var gzip=new GZIPInputStream(new ByteArrayInputStream(stored))) {
            byte[] out=gzip.readNBytes(MAX+1);
            if(out.length>MAX) throw new UnsupportedOperationException("world_folder decompression limit");
            return out;
        }
    }
    private static byte[] unzipPrefix(byte[] stored) throws IOException {
        var prefix=new ByteArrayOutputStream();
        try(var gzip=new GZIPInputStream(new ByteArrayInputStream(stored))) {
            byte[] page=new byte[8192];
            try {
                for(int count;(count=gzip.read(page))>0;) {
                    if(prefix.size()+count>MAX) throw new UnsupportedOperationException("world_folder decompression limit");
                    prefix.write(page,0,count);
                }
            } catch(IOException invalidTail) {
                if(prefix.size()==0) throw invalidTail;
                // Named NBT is read before the source checks any trailing compressed footer.
                // Incomplete data is still rejected by the bounded root decoder.
            }
        }
        return prefix.toByteArray();
    }
    private static Tag ordered(Tag value) {
        if(value instanceof CompoundTag map) {
            var out=new HashMap<String,Tag>();
            for(var e:map.children().entrySet()) out.put(e.getKey(),ordered(e.getValue()));
            return new CompoundTag(out);
        }
        if(value instanceof ListTag list) return new ListTag(list.elementType(),list.elements().stream().map(WorldFolderOracle::ordered).toList());
        return value;
    }
    private static byte[] gzip(byte[] data) throws IOException {
        var out=new ByteArrayOutputStream();
        try(var gzip=new GZIPOutputStream(out)) { gzip.write(data); }
        return out.toByteArray();
    }
    private IllegalArgumentException error(String reason) {
        return new IllegalArgumentException("operation "+step+": "+reason);
    }
    private void requireOpen() { if(!open) throw error("the folder isn't open"); }
    private void count(List<?> op,int count) { if(op.size()!=count+1) throw error("takes "+count+" arguments"); }
    private String text(List<?> op,int index,String key) {
        if(op.get(index) instanceof String text) return text;
        throw error(key+" must be a string");
    }
    private String inside(List<?> op,boolean empty) {
        String value=text(op,1,"name");
        if((value.isEmpty() && !empty)||value.startsWith("/")||value.contains("\\")||value.contains(":")||
                List.of(value.split("/")).contains("..")||value.length()>1024||value.chars().filter(c -> c=='/').count()>64)
            throw error("`"+value+"` isn't in the world's folder");
        return value;
    }
    private byte[] blob(List<?> op,List<byte[]> blobs,int index) {
        if(!(op.get(index) instanceof Long n) || n<Integer.MIN_VALUE || n>Integer.MAX_VALUE)
            throw error("blob must be a 32-bit integer");
        int i=n.intValue();
        if(i<0 || i>=blobs.size()) throw error("no blob "+i);
        var data=blobs.get(i);
        if(data.length>MAX) throw new UnsupportedOperationException("world_folder file size limit");
        return data;
    }
    private boolean stats(List<?> op) {
        String value=text(op,1,"kind");
        if(value.equals("stats")) return true;
        if(value.equals("advancements")) return false;
        throw error("`"+value+"` isn't advancements or stats");
    }
    private String progressPath(boolean stats,List<?> op) {
        String uuid=text(op,2,"UUID");
        if(uuid.isEmpty() || uuid.contains("/") || uuid.contains("\\") || uuid.contains("..") || uuid.contains(":"))
            throw error("`"+uuid+"` isn't a name in the folder");
        return "world/players/"+(stats?"stats":"advancements")+"/"+uuid+".json";
    }
    private UUID uuid(List<?> op,int index) {
        try { return UUID.fromString(text(op,index,"UUID")); }
        catch(IllegalArgumentException invalid) { throw error("the UUID isn't one"); }
    }
    static int rawInt(Tag tag,int fallback) {
        return switch(tag) {
            case ByteTag b -> b.value(); case ShortTag s -> s.value(); case IntTag i -> i.value();
            case LongTag l -> (int)l.value(); case FloatTag f -> (int)Math.floor(f.value());
            case DoubleTag d -> (int)Math.floor(d.value()); case null,default -> fallback;
        };
    }
}
