package calcite.plugin;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

final class PluginDataStore {
    static final int MAX_RECORD_BYTES = 1_048_576;
    private static final int MAX_RECORDS = 16_384;
    private static final long MAX_FILE_BYTES = 64L * 1024 * 1024;
    private static final int MAGIC = 0x434a5031; // CJP1, Java-only format

    private final Path file;
    private final PluginRecordTombstone deletion;
    private String persisted;
    private final Map<PluginDataKey, byte[]> values = new HashMap<>();
    private boolean dirty;
    // Opt-in only by the already trusted local JVM host; the detached data
    // service retains its original serial ownership path.
    private DirectoryOwner directoryOwner;

    static final class DirectoryOwner {
        private final Path path;
        private final Map<Path,Object> keys;
        private DirectoryOwner(Path path,Map<Path,Object> keys){this.path=path;this.keys=Map.copyOf(keys);}
        static DirectoryOwner capture(Path path)throws IOException{
            var keys=new HashMap<Path,Object>();
            for(Path at=path;at!=null;at=at.getParent()){
                var a=Files.readAttributes(at,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                // On providers without persistent identity or with indirect
                // ancestors retain the existing serial path.
                if(!a.isDirectory()||a.fileKey()==null)return null;
                keys.put(at,a.fileKey());
            }
            return new DirectoryOwner(path,keys);
        }
        Object key(){return keys.get(path);}
        void requireCurrent()throws IOException{
            for(var entry:keys.entrySet()){
                var a=Files.readAttributes(entry.getKey(),java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(!a.isDirectory()||!entry.getValue().equals(a.fileKey()))
                    throw new IOException("plugin record directory owner changed: "+path.getFileName());
            }
        }
    }

    private void bindDirectoryOwner(DirectoryOwner root)throws IOException{
        if(root==null)return;
        if(!root.path.equals(file.getParent().getParent()))throw new IOException("plugin record root differs");
        root.requireCurrent();
        directoryOwner=DirectoryOwner.capture(file.getParent());
        if(directoryOwner!=null){
            for(var entry:root.keys.entrySet())
                if(!entry.getValue().equals(directoryOwner.keys.get(entry.getKey())))
                    throw new IOException("plugin record root changed");
            directoryOwner.requireCurrent();
            deletion.bindDirectoryOwner(directoryOwner);
        }
    }
    Object parallelKey(){return directoryOwner==null?null:directoryOwner.key();}
    Object parallelFileKey()throws IOException{
        requireDirectoryOwner();
        try{
            var attributes=Files.readAttributes(file,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            return attributes.isRegularFile()?attributes.fileKey():null;
        }catch(java.nio.file.NoSuchFileException absent){return new Object();}
    }
    boolean dirty(){return dirty;}
    private void requireDirectoryOwner()throws IOException{if(directoryOwner!=null)directoryOwner.requireCurrent();}


    PluginDataStore(Path directory) throws IOException {this(directory,false,null);}
    PluginDataStore(Path directory, boolean existing) throws IOException {this(directory,requireExisting(existing),null);}
    private static boolean requireExisting(boolean existing){
        if(!existing)throw new IllegalArgumentException("use new-store constructor");
        return true;
    }
    PluginDataStore(Path directory,boolean existing,DirectoryOwner root)throws IOException{
        if(root!=null)root.requireCurrent();
        if(!existing)Files.createDirectory(directory);
        else if(Files.isSymbolicLink(directory)||!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("Invalid plugin state directory");
        file=directory.resolve("records-v1.bin");
        deletion=new PluginRecordTombstone(directory,MAX_FILE_BYTES);
        bindDirectoryOwner(root);
        if(!existing)return;
        deletion.recover();
        persisted=deletion.image();
        if(persisted==null)return;
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > MAX_FILE_BYTES)
            throw new IOException("Invalid plugin state snapshot");
        try (var input = new DataInputStream(new BufferedInputStream(
                Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)))) {
            if (input.readInt() != MAGIC) throw new IOException("Unexpected plugin data format");
            int count = input.readInt();
            if (count < 0 || count > MAX_RECORDS) throw new IOException("Invalid plugin record count");
            long total = 0;
            for (int i = 0; i < count; i++) {
                int owner = input.readUnsignedByte();
                if (owner >= PluginDataKey.Owner.values().length) throw new IOException("Invalid owner");
                var key = new PluginDataKey(PluginDataKey.Owner.values()[owner], input.readUTF(),
                        PluginDataKey.Lifetime.SAVED, input.readUTF());
                int size = input.readInt();
                if (size < 0 || size > MAX_RECORD_BYTES || (total += size) > MAX_FILE_BYTES)
                    throw new IOException("Invalid record size");
                byte[] blob = input.readNBytes(size);
                if (blob.length != size || values.put(key, blob) != null)
                    throw new IOException("Invalid or repeated record");
            }
            if (input.read() != -1) throw new IOException("Trailing data in plugin snapshot");
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid plugin state key", e);
        }
        if(!persisted.equals(deletion.image()))throw new IOException("Plugin record image changed during load");
    }

    Optional<byte[]> get(PluginDataKey key) {
        var bytes = values.get(key);
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }

    void apply(Map<PluginDataKey, Optional<byte[]>> changes) {
        if (changes.isEmpty()) return;
        // Check the whole transaction first; do not partially commit a failed quota check.
        int count = values.size();
        long bytes = 0;
        for (var entry : values.entrySet()) bytes += cost(entry.getKey(), entry.getValue());
        for (var entry : changes.entrySet()) {
            var old = values.get(entry.getKey());
            if (old != null) { count--; bytes -= cost(entry.getKey(), old); }
            var value = entry.getValue();
            if (value.isPresent()) { count++; bytes += cost(entry.getKey(), value.get()); }
        }
        if (count > MAX_RECORDS || bytes > MAX_FILE_BYTES - 8)
            throw new IllegalStateException("plugin data quota exceeded");
        for (var entry : changes.entrySet()) {
            var key = entry.getKey();
            if (entry.getValue().isPresent()) values.put(key, entry.getValue().get().clone());
            else values.remove(key);
            if (key.lifetime() == PluginDataKey.Lifetime.SAVED) dirty = true;
        }
    }

    void forgetSession(PluginDataKey.Owner owner, String id) {
        values.keySet().removeIf(key -> key.lifetime() == PluginDataKey.Lifetime.SESSION
                && (key.owner() == owner && key.ownerId().equals(id)
                    || owner == PluginDataKey.Owner.WORLD && key.chunkIn(id)));
    }

    void forgetSessions() {
        values.keySet().removeIf(key -> key.lifetime() == PluginDataKey.Lifetime.SESSION);
    }

    void flush() throws IOException {
        if (!dirty) return;
        requireDirectoryOwner();
        // Replay a committed intent before starting a newer checkpoint.
        // The local owner's persisted baseline may already be physically gone.
        if(deletion.recoverPending())persisted=null;
        var saved = new TreeMap<PluginDataKey, byte[]>();
        for (var entry : values.entrySet())
            if (entry.getKey().lifetime() == PluginDataKey.Lifetime.SAVED)
                saved.put(entry.getKey(), entry.getValue());
        if(saved.isEmpty()){
            deletion.delete(persisted);requireDirectoryOwner();persisted=null;dirty=false;return;
        }
        if(!java.util.Objects.equals(persisted,deletion.image()))
            throw new IOException("Plugin record image changed before checkpoint");
        requireDirectoryOwner();
        var temp = Files.createTempFile(file.getParent(), ".plugin-state-", ".bin");
        try {
            try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))) {
                output.writeInt(MAGIC);
                output.writeInt(saved.size());
                for (var entry : saved.entrySet()) {
                    var key = entry.getKey();
                    output.writeByte(key.owner().ordinal());
                    output.writeUTF(key.ownerId());
                    output.writeUTF(key.name());
                    output.writeInt(entry.getValue().length);
                    output.write(entry.getValue());
                }
            }
            PluginRecordTombstone.forceFile(temp);
            String expected=deletion.digest(temp);
            if(!java.util.Objects.equals(persisted,deletion.image()))throw new IOException("Plugin record image changed before publication");
            requireDirectoryOwner();
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            persisted=expected;
            if(!expected.equals(deletion.image()))throw new IOException("Plugin record snapshot publication differs");
            PluginRecordTombstone.forceDirectory(file.getParent());
            requireDirectoryOwner();
            dirty = false;
        } finally {
            // Never clean up a path in a substituted plugin directory.
            requireDirectoryOwner();
            Files.deleteIfExists(temp);
        }
    }

    // Conservative modified-UTF size bound, including integral fields.
    private static long cost(PluginDataKey k, byte[] b) {
        return b.length + 9L + 3L * (k.ownerId().length() + k.name().length());
    }
}
