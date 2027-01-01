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
    private Object persistedKey;
    private boolean anew; // the preceding physical write failed, even if the new name is visible
    // Native plugin.storage keeps transient records out of the saved-file
    // map. Keep the same split here and account the existing combined
    // conservative quota once per changed record rather than once per tick
    // for every retained record.
    private final Map<PluginDataKey,byte[]> saved=new HashMap<>(),sessions=new HashMap<>();
    private long savedCost,sessionCost;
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
                if (blob.length != size || saved.put(key, blob) != null)
                    throw new IOException("Invalid or repeated record");
                savedCost+=cost(key,blob);
            }
            if (input.read() != -1) throw new IOException("Trailing data in plugin snapshot");
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid plugin state key", e);
        }
        if(!persisted.equals(deletion.image()))throw new IOException("Plugin record image changed during load");
        persistedKey=attributes(file).fileKey();
    }

    Optional<byte[]> get(PluginDataKey key) {
        var bytes = records(key).get(key);
        return bytes == null ? Optional.empty() : Optional.of(bytes.clone());
    }

    private Map<PluginDataKey,byte[]> records(PluginDataKey key){
        return key.lifetime()==PluginDataKey.Lifetime.SAVED?saved:sessions;
    }

    void apply(Map<PluginDataKey, Optional<byte[]>> changes) {
        if(changes.isEmpty())return;
        // Check the complete transaction before changing either lifetime.
        // A cold image can exceed the conservative runtime accounting even
        // if its serialized size was valid: keep the same repair-by-removal
        // rule, never grant a larger quota to restored records.
        int count=saved.size()+sessions.size();
        long nextSaved=savedCost,nextSession=sessionCost;
        for(var entry:changes.entrySet()){
            var key=entry.getKey();var old=records(key).get(key);long delta=0;
            if(old!=null){count--;delta-=cost(key,old);}
            var value=entry.getValue();
            if(value.isPresent()){count++;delta+=cost(key,value.get());}
            if(key.lifetime()==PluginDataKey.Lifetime.SAVED)nextSaved+=delta;else nextSession+=delta;
        }
        if(count>MAX_RECORDS||nextSaved+nextSession>MAX_FILE_BYTES-8)
            throw new IllegalStateException("plugin data quota exceeded");
        for(var entry:changes.entrySet()){
            var key=entry.getKey();var values=records(key);
            if(entry.getValue().isPresent())values.put(key,entry.getValue().get().clone());
            else values.remove(key);
            if(key.lifetime()==PluginDataKey.Lifetime.SAVED)dirty=true;
        }
        savedCost=nextSaved;sessionCost=nextSession;
    }

    void forgetSession(PluginDataKey.Owner owner,String id){
        var it=sessions.entrySet().iterator();
        while(it.hasNext()){
            var row=it.next();var key=row.getKey();
            if(key.owner()==owner&&key.ownerId().equals(id)
                    ||owner==PluginDataKey.Owner.WORLD&&key.chunkIn(id)){
                sessionCost-=cost(key,row.getValue());it.remove();
            }
        }
    }

    /** Exact departed chunk owner IDs in one pass; saved records are not touched. */
    void forgetChunkSessions(java.util.Set<String> ids){
        if(ids.isEmpty())return;
        var it=sessions.entrySet().iterator();
        while(it.hasNext()){
            var entry=it.next();var key=entry.getKey();
            if(key.owner()==PluginDataKey.Owner.CHUNK&&ids.contains(key.ownerId())){
                sessionCost-=cost(key,entry.getValue());it.remove();
            }
        }
    }

    void forgetSessions(){
        sessions.clear();sessionCost=0;
    }

    /** Same trusted leaf replacement only, after its predecessor's last
     * successful flush and a fresh physical saved-image load. No session
     * state is written to disk or shared by reference with the retired incarnation. */
    void carryReloadSessions(PluginDataStore previous)throws IOException{
        if(previous.sessions.isEmpty())return;
        if(previous==this||!file.equals(previous.file)||previous.dirty||!sessions.isEmpty()
                ||directoryOwner==null||previous.directoryOwner==null)
            throw new IOException("plugin reload session owner differs");
        previous.requireDirectoryOwner();requireDirectoryOwner();
        if(!directoryOwner.keys.equals(previous.directoryOwner.keys)
                ||!java.util.Objects.equals(persisted,previous.persisted)
                ||!java.util.Objects.equals(persistedKey,previous.persistedKey))
            throw new IOException("plugin reload record image changed");
        writableSource(); // revalidate the physical saved image at the actual handoff
        if(saved.size()+previous.sessions.size()>MAX_RECORDS
                ||savedCost+previous.sessionCost>MAX_FILE_BYTES-8)
            throw new IOException("plugin reload session quota exceeded");
        for(var entry:previous.sessions.entrySet())sessions.put(entry.getKey(),entry.getValue().clone());
        sessionCost=previous.sessionCost;
    }

    private static java.nio.file.attribute.BasicFileAttributes attributes(Path path)throws IOException{
        var a=Files.readAttributes(path,java.nio.file.attribute.BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.size()>MAX_FILE_BYTES)throw new IOException("invalid plugin-owned record image");
        return a;
    }
    private static boolean same(java.nio.file.attribute.BasicFileAttributes a,java.nio.file.attribute.BasicFileAttributes b){
        return java.util.Objects.equals(a.fileKey(),b.fileKey())&&a.size()==b.size()
                &&a.lastModifiedTime().equals(b.lastModifiedTime());
    }
    private record Source(java.nio.file.attribute.BasicFileAttributes attributes,String digest){}
    private static boolean same(Source a,Source b){
        return a==null?b==null:b!=null&&same(a.attributes,b.attributes)&&a.digest.equals(b.digest);
    }

    /** Native replace_file opens the existing name writable even on a no-op.
     * Do not create a previously absent name here: the existing Java
     * publication still stages and atomically creates its whole snapshot. */
    private Source writableSource()throws IOException{
        requireDirectoryOwner();
        java.nio.file.attribute.BasicFileAttributes a;
        try{a=attributes(file);}catch(java.nio.file.NoSuchFileException absent){
            if(persisted!=null)throw new IOException("Plugin record image changed before checkpoint",absent);
            return null;
        }
        if(persisted==null||persistedKey!=null&&!persistedKey.equals(a.fileKey()))
            throw new IOException("Plugin record image changed before checkpoint");
        try(var channel=java.nio.channels.FileChannel.open(file,java.nio.file.StandardOpenOption.READ,
                java.nio.file.StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)){
            if(channel.size()!=a.size())throw new IOException("Plugin record image changed before checkpoint");
            var hash=java.security.MessageDigest.getInstance("SHA-256");
            var block=java.nio.ByteBuffer.allocate(8192);
            long total=0;
            for(int n;(n=channel.read(block))!=-1;){
                if(n<=0||(total+=n)>a.size())throw new IOException("Plugin record image changed before checkpoint");
                block.flip();hash.update(block);block.clear();
            }
            var after=attributes(file);
            String digest=java.util.HexFormat.of().formatHex(hash.digest());
            if(total!=a.size()||channel.size()!=a.size()||!same(a,after)||!persisted.equals(digest))
                throw new IOException("Plugin record image changed before checkpoint");
            requireDirectoryOwner();
            return new Source(after,digest);
        }catch(java.security.NoSuchAlgorithmException impossible){throw new AssertionError(impossible);}
    }

    private static void encode(DataOutputStream output,Map<PluginDataKey,byte[]> ordered)throws IOException{
        output.writeInt(MAGIC);output.writeInt(ordered.size());
        for(var entry:ordered.entrySet()){
            var key=entry.getKey();
            output.writeByte(key.owner().ordinal());output.writeUTF(key.ownerId());output.writeUTF(key.name());
            output.writeInt(entry.getValue().length);output.write(entry.getValue());
        }
    }
    private static final class Different extends IOException{
        @Override public synchronized Throwable fillInStackTrace(){return this;}
    }
    /** Compare the actual existing bytes in bounded chunks. No temporary
     * file, whole second image, or trusting a digest alone for equality. */
    private boolean unchanged(Map<PluginDataKey,byte[]> ordered)throws IOException{
        try(var input=new BufferedInputStream(Files.newInputStream(file,LinkOption.NOFOLLOW_LINKS))){
            var sink=new java.io.OutputStream(){
                final byte[] block=new byte[8192];
                @Override public void write(int b)throws IOException{if(input.read()!=(b&255))throw new Different();}
                @Override public void write(byte[] b,int off,int len)throws IOException{
                    for(int left=len;left>0;){
                        int n=Math.min(left,block.length);
                        if(input.readNBytes(block,0,n)!=n||!java.util.Arrays.equals(block,0,n,b,off,off+n))throw new Different();
                        off+=n;left-=n;
                    }
                }
            };
            var output=new DataOutputStream(new BufferedOutputStream(sink));
            try{encode(output,ordered);output.flush();}
            catch(Different different){return false;}
            return input.read()==-1;
        }
    }

    void flush()throws IOException{
        if(!dirty)return;
        try{flushDirty();anew=false;}
        catch(IOException|RuntimeException failure){anew=true;dirty=true;throw failure;}
    }

    private void flushDirty()throws IOException{
        requireDirectoryOwner();
        // Replay a committed deletion intent before starting the next
        // nonempty checkpoint. Its previous physical name may be gone.
        if(deletion.recoverPending()){persisted=null;persistedKey=null;}
        if(saved.isEmpty()){
            if(persistedKey!=null&&!persistedKey.equals(attributes(file).fileKey()))
                throw new IOException("Plugin record image changed before deletion");
            deletion.delete(persisted);requireDirectoryOwner();persisted=null;persistedKey=null;dirty=false;return;
        }
        var previous=writableSource();
        var ordered=new TreeMap<>(saved);
        if(previous!=null&&!anew&&unchanged(ordered)){
            if(!same(previous,writableSource()))throw new IOException("Plugin record image changed before checkpoint");
            dirty=false;return;
        }
        requireDirectoryOwner();
        var temp=Files.createTempFile(file.getParent(),".plugin-state-",".bin");
        try{
            try(var output=new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(temp)))){
                encode(output,ordered);
            }
            PluginRecordTombstone.forceFile(temp);
            String expected=deletion.digest(temp);var staged=attributes(temp);
            if(!same(previous,writableSource()))throw new IOException("Plugin record image changed before publication");
            requireDirectoryOwner();
            Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
            // Publication may be visible but not durable. Retain its exact
            // new source for the native anew reissue, not a no-op receipt.
            persisted=expected;persistedKey=staged.fileKey();
            var moved=writableSource();
            if(moved==null||!same(staged,moved.attributes))throw new IOException("Plugin record snapshot publication differs");
            PluginRecordTombstone.forceDirectory(file.getParent());
            requireDirectoryOwner();
            if(!same(moved,writableSource()))throw new IOException("Plugin record image changed after publication");
            dirty=false;
        }finally{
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
